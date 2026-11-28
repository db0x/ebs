package de.db0x.ebs.store;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs against a real SQLite file, set up by the real migrations: what is
 * worth testing here is that the mapping, the upsert and the transaction
 * actually work on SQLite - not that Mockito returns what it was told.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:sqlite:" + SettingsStoreTest.DATABASE)
class SettingsStoreTest {

    static final String DATABASE = "target/settings-store-test.db";

    @Autowired
    private SettingsStore store;

    @Autowired
    private SettingRepository repository;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void emptyTheTable() {
        repository.deleteAll();
    }

    @Test
    void readsBackWhatItWrote() {
        store.write(Map.of("chargeguard.enabled", "true"));

        assertEquals(Optional.of("true"), store.read("chargeguard.enabled"));
    }

    @Test
    void isEmptyForAnUnknownKey() {
        assertEquals(Optional.empty(), store.read("nothing.here"));
    }

    /**
     * The key is assigned rather than generated, so this is the case where
     * JPA has to merge instead of insert.
     */
    @Test
    void overwritesAnExistingKey() {
        store.write(Map.of("chargeguard.threshold-percent", "40"));
        store.write(Map.of("chargeguard.threshold-percent", "55"));

        assertEquals(Optional.of("55"), store.read("chargeguard.threshold-percent"));
        assertEquals(1, repository.count());
    }

    /**
     * Read past Hibernate with a connection of its own: only what is really
     * in the file survives a restart of the backend.
     */
    @Test
    void arrivesOnDisk() throws Exception {
        store.write(Map.of("chargeguard.enabled", "true"));

        assertEquals("true", readDirectly("chargeguard.enabled"));
    }

    /**
     * The promise of the transaction: never one half of a setting without the
     * other. The second value is null and violates NOT NULL, so the first one
     * must be gone again afterwards.
     */
    @Test
    void writesAllOrNothing() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("chargeguard.threshold-percent", "55");
        values.put("chargeguard.enabled", null);

        store.write(values);

        assertEquals(Optional.empty(), store.read("chargeguard.threshold-percent"));
        assertEquals(0, repository.count());
    }

    /**
     * A database that cannot be reached costs the setting, not the backend:
     * reading yields nothing and writing stays quiet, both without throwing.
     */
    @Test
    void staysQuietOnAnUnusableDatabase() {
        SettingRepository broken = mock(SettingRepository.class);
        when(broken.findById(anyString())).thenThrow(new IllegalStateException("no database"));
        when(broken.saveAll(any())).thenThrow(new IllegalStateException("no database"));
        SettingsStore store = new SettingsStore(broken, transactions);

        store.write(Map.of("chargeguard.enabled", "true"));

        assertTrue(store.read("chargeguard.enabled").isEmpty());
    }

    private String readDirectly(String key) throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + DATABASE);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT value FROM setting WHERE key = '" + key + "'")) {
            return rows.next() ? rows.getString(1) : null;
        }
    }
}
