package de.db0x.ebs.store;

import org.springframework.data.repository.CrudRepository;

/**
 * The key is assigned, never generated, so {@code save()} merges: an
 * existing row is updated, a new one inserted - which is exactly the upsert
 * the settings need.
 */
interface SettingRepository extends CrudRepository<Setting, String> {
}
