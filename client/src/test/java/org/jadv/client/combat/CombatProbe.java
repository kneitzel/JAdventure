package org.jadv.client.combat;

/** Observe the painted controls from end-to-end account checks.
 * @param tools the visit under test */
public record CombatProbe(CombatTools tools) {
    /** @return current readiness */
    public String status() { return ((BattlePanel)tools.getBattle()).status(); }
    /** @return current target */
    public String target() { return ((BattlePanel)tools.getBattle()).target(); }
    /** @param part expected event
     * @return displayed in this visit */
    public boolean contains(String part) { return ((BattlePanel)tools.getBattle()).contains(part); }
    /** @return filtered rows */
    public int matches() { return ((BattlePanel)tools.getBattle()).matches(); }
    /** @return quick slot */
    public String shortcut() { return ((SkillPanel)tools.getSkills()).shortcut(); }
}
