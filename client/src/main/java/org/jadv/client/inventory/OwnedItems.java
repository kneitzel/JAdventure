package org.jadv.client.inventory;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;

import static org.jadv.protocol.extension.Wizard.*;

/** Personal item controls for a single confirmed inventory revision.
 * @param version private revision or -1 during withdrawal
 * @param inventory carried pieces from the live release
 * @param equipment worn pieces of observation zero only
 * @param storage private pieces at the current contact
 * @param bank access indication from the matching detail read or empty while unavailable
 * @param stats approved load, strength and source lines
 * @param effects approved categories and remaining times
 */
record OwnedItems(long version, List<Piece> inventory, List<Piece> equipment, List<Piece> storage, String bank,
                  List<String> stats, List<String> effects) {
    /** Existing owner response indicating current contact outside combat. */
    private static final String ACCESS = "Lager zugänglich";
    /** No private release, including during a gap. */
    static final OwnedItems EMPTY = new OwnedItems(-1, List.of(), List.of(), List.of(), "", List.of(), List.of());

    /** A single row always represents a whole piece, including all units in a stack.
     * @param id permanent private identifier
     * @param name displayed item name
     * @param units confirmed quantity
     * @param wearable whether the item type offers a slot
     * @param warning required level of explicit consent, empty when loss is unavailable
     * @param protectedItem whether the server reports a lock or reservation
     * @param type released catalogue key
     * @param place confirmed location, empty until a matching read
     * @param bag numbered position of an attached bag or empty
     * @param grade server quality label or empty
     * @param colour corresponding colour, white if the grade was omitted
     * @param mass effective mass of this entry in grams, negative if unavailable
     * @param locked optional personal lock, independent of mandatory protection
     * @param stack whether the frame carries a material quantity
     */
    record Piece(String id, String name, int units, boolean wearable, String warning, boolean protectedItem,
                 String type, String place, String bag, String grade, Color colour, int mass, Boolean locked, boolean stack,
                 ItemComparisonView comparison) {
        /** Identify containers even before attachment.
         * @return whether the type occupies a bag slot
         */
        boolean container() { return type.equals("bag") || type.equals("pack") || type.equals("quiver"); }

        /** Compare type and stack identities. Location and protection are checked before submitting.
         * @param other potential destination
         * @return whether the other piece is a separate stack of this type
         */
        boolean matches(Piece other) {
            return stack && other.stack && !id.equals(other.id) && type.equals(other.type);
        }
    }

    /** Find only equipped containers, in physical slot order.
     * @return containers available as destinations
     */
    List<Piece> bags() {
        return equipment.stream().filter(p -> p.container() && !p.bag().isEmpty())
                .sorted(Comparator.comparing(Piece::bag)).toList();
    }

    /** Select a single slot from the confirmed inventory, including an empty bag.
     * @param bag numbered slot name
     * @return confirmed contents in stable instance order
     */
    List<Piece> contents(String bag) {
        return inventory.stream().filter(p -> p.place().equals(bag)).toList();
    }

    /** List material destinations across carried and equipped stacks.
     * @param source selected material
     * @return comparable instances, without privately stored entries
     */
    List<Piece> matches(Piece source) {
        return java.util.stream.Stream.concat(inventory.stream(), equipment.stream()).filter(source::matches).toList();
    }

    /** Check the contact indication separately from the presence of stored pieces.
     * @return true even at an empty accessible store
     */
    boolean access() { return bank.equals(ACCESS); }

    /** A read can add warnings and storage, never substitute a carried or equipped piece.
     * @param play current reconstructed release or null
     * @param details optional owner response
     * @return available personal rows, falling back to the live projection on invalid detail fields
     */
    static OwnedItems read(Play play, Struct details) {
        if (play == null || play.frame() == null || play.inventoryRevision() == null) return EMPTY;
        var frame = play.frame();
        var self = frame.actors().stream().filter(a -> a.observation() == 0).findFirst().orElse(null);
        if (self == null) return EMPTY;
        long version = play.inventoryRevision();
        if (details != null) {
            try {
                if (text(details, "version").equals(Long.toString(version))) {
                    String bank = text(details, "bank");
                    var extra = new HashMap<String, Struct>();
                    var stored = new ArrayList<Piece>();
                    for (var row : rows(details, "items")) {
                        String id = text(row, "id");
                        if (extra.put(id, row) != null) throw new IllegalArgumentException("Stück doppelt");
                        if (text(row, "place").equals("Lager") && bank.equals(ACCESS)) {
                            int units = index(row, "units");
                            if (units < 1 || frame.types().containsKey(id)) throw new IllegalArgumentException("Lagerplatz");
                            stored.add(describe(row, id, text(row, "type"), units, false, false));
                        }
                    }
                    stored.sort(Comparator.comparing(Piece::id));
                    return new OwnedItems(version, pieces(frame, frame.inventory(), extra),
                            pieces(frame, self.equipped(), extra), List.copyOf(stored), bank,
                            stats(details), field(details, "effects").lines().filter(line -> !line.isBlank()).toList());
                }
            } catch (IllegalArgumentException ignored) {
                // Discard the whole malformed supplement, including any earlier permission.
            }
        }
        return new OwnedItems(version, pieces(frame, frame.inventory(), Map.of()),
                pieces(frame, self.equipped(), Map.of()), List.of(), "", List.of(), List.of());
    }

    /** Read optional presentation text without coercing an invalid field.
     * @param row private response or piece
     * @param key presentation field
     * @return released value or empty if absent
     * @throws IllegalArgumentException if present with another wire type
     */
    private static String field(Struct row, String key) {
        return row.containsFields(key) ? text(row, key) : "";
    }

    /** Keep load, strength and contributing sources in the order sent by the server.
     * @param details matching read
     * @return one line per value, with the two parts of the load separated
     * @throws IllegalArgumentException for mistyped fields
     */
    private static List<String> stats(Struct details) {
        var lines = new ArrayList<String>();
        String load = field(details, "load");
        if (!load.isEmpty()) lines.addAll(List.of(load.split(" · ")));
        String burden = field(details, "burden");
        if (!burden.isBlank()) lines.add(burden);
        String strength = field(details, "strength");
        if (!strength.isEmpty()) lines.add(strength);
        String sources = field(details, "sources");
        if (!sources.isBlank()) {
            lines.add("Quellen");
            sources.lines().forEach(lines::add);
        }
        return List.copyOf(lines);
    }

    /** Project only the approved presentation and protection fields of a matched row.
     * @param row confirmed detail
     * @param id verified identifier
     * @param type released catalogue key
     * @param units confirmed quantity
     * @param wearable whether the item can be worn
     * @param stack whether a material quantity was released
     * @return immutable display values
     * @throws IllegalArgumentException for invalid field types or colours
     */
    private static Piece describe(Struct row, String id, String type, int units, boolean wearable, boolean stack) {
        boolean protectedItem = field(row, "detail").startsWith("Geschützt");
        Boolean locked = null;
        if (row.containsFields("locked")) {
            var value = row.getFieldsOrThrow("locked");
            if (!value.hasBoolValue()) throw new IllegalArgumentException("Schutzstatus");
            locked = value.getBoolValue();
            protectedItem |= locked;
        }
        String warning = field(row, "warning");
        if (!row.containsFields("detail") || protectedItem
                || !warning.equals("CONFIRMED") && !warning.equals("VALUABLE")) warning = "";
        String colour = field(row, "colour");
        if (!colour.isEmpty() && !colour.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Stufenfarbe");
        String bag = field(row, "bag");
        if (!bag.isEmpty() && !bag.matches("Tasche [1-4]")) throw new IllegalArgumentException("Taschenplatz");
        return new Piece(id, text(row, "name"), units, wearable, warning, protectedItem, type, text(row, "place"),
                bag, field(row, "grade"), colour.isEmpty() ? Color.WHITE : Color.decode(colour),
                row.containsFields("mass") ? index(row, "mass") : -1, locked, stack, ItemComparisonView.read(row));
    }

    /** Enrich confirmed rows only on an exact match, independently of any public identifiers.
     * @param frame personal projection
     * @param ids owned piece identifiers in one location
     * @param extra matching private read by identifier
     * @return stable order across movement frames
     * @throws IllegalArgumentException for an invalid detail field
     */
    private static List<Piece> pieces(Frame frame, Set<String> ids, Map<String, Struct> extra) {
        return ids.stream().sorted().map(id -> {
            String key = frame.types().get(id);
            var type = Game.ACCOUNT_TYPES.get(key);
            boolean wearable = type != null && !type.slots().isEmpty();
            int units = frame.amounts().getOrDefault(id, 1);
            boolean stack = frame.amounts().containsKey(id);
            var row = extra.get(id);
            if (row != null && text(row, "type").equals(key) && index(row, "units") == units) {
                String place = text(row, "place");
                if (frame.inventory().contains(id) ? place.equals("Inventar") || place.matches("Tasche [1-4]")
                        : place.equals("Angelegt")) return describe(row, id, key, units, wearable, stack);
            }
            return new Piece(id, type == null ? "Gegenstand" : type.name(), units, wearable, "", false,
                    key, "", "", "", Color.WHITE, -1, null, stack, null);
        }).toList();
    }
}
