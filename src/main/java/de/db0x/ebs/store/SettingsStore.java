package de.db0x.ebs.store;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The settings made in the menu, kept in a SQLite file.
 *
 * <p>Shared infrastructure like {@code brainsnail}, not a domain: each domain
 * stores its values under keys of its own and sees neither the repository nor
 * the table.
 *
 * <p>This sits in front of {@link SettingRepository} rather than letting the
 * domains use it directly, because it adds what a repository does not: no
 * database error may take the backend down. A corrupt or read-only file costs
 * persistence, not operation, so both methods swallow everything and only
 * report it to the log.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class SettingsStore {

    private final SettingRepository repository;
    private final TransactionTemplate transactions;

    /**
     * The stored value, empty if there is none yet - and likewise if the file
     * cannot be read. Either way the caller stays on its default.
     */
    public Optional<String> read(String key) {
        try {
            return repository.findById(key).map(Setting::getValue);
        } catch (Exception e) {
            log.warn("💾 could not read setting '{}' - falling back to its default", key, e);
            return Optional.empty();
        }
    }

    /**
     * Writes all values in one transaction, so one half of a setting can
     * never end up in the file without the other.
     *
     * <p>The transaction is spanned by hand rather than by {@code @Transactional}:
     * the exception has to be caught outside it, otherwise a half-written
     * transaction would still be committed.
     */
    public void write(Map<String, String> values) {
        String updatedAt = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                ZonedDateTime.now(ZoneId.of("Europe/Berlin")).truncatedTo(ChronoUnit.SECONDS));
        try {
            List<Setting> settings = values.entrySet().stream()
                    .map(value -> new Setting(value.getKey(), value.getValue(), updatedAt))
                    .toList();
            transactions.executeWithoutResult(status -> repository.saveAll(settings));
        } catch (Exception e) {
            log.warn("💾 could not persist {} - the setting stays in memory until the next restart", values.keySet(), e);
        }
    }
}
