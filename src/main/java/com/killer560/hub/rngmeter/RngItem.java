package com.killer560.hub.rngmeter;

/** One RNG-meter drop. {@code group} is its floor or area; {@code pityXp} the meter XP that guarantees it. */
public record RngItem(String group, String name, String id, RngSource source, long pityXp, boolean soulbound) {
}
