package de.db0x.ebs.chargeguard;

/**
 * The charge guard's whole state: whether it watches at all and the house
 * battery level (in percent) below which a running charge is stopped.
 *
 * <p>Deliberately not persisted - a restart of the backend is a fresh start
 * with the guard off, so a forgotten setting can never keep stopping charges
 * days later.
 */
public record ChargeGuardSettings(boolean enabled, int thresholdPercent) {
}
