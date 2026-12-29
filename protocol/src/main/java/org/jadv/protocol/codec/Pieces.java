package org.jadv.protocol.codec;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;

/** Each changed ID replaces its type and location together. Only the owner sees quantities.
 * @param types complete or changed types
 * @param ground loose positions
 * @param inventory carried IDs
 * @param amounts private lot contents
 * @param groundGrades grades of identified loose pieces */
public record Pieces(Map<String,String> types,Map<String,Point> ground,Set<String> inventory,Map<String,Integer> amounts,
              Map<String,ItemGrade> groundGrades) {
    /** Combined bound for ground, private pieces and public appearance keys. */
    static final int LIMIT=512;
    /** Maximum simultaneous observations in one account stream. */
    static final int ACTORS=4096;

    /** Expose the piece columns of an existing projection.
     * @param frame filtered personal release
     * @return existing columns without copying */
    public static Pieces of(Frame frame) {
        return new Pieces(frame.types(),frame.ground(),frame.inventory(),frame.amounts(),frame.groundGrades());
    }

    /** Prepare empty columns for a new projection.
     * @return mutable destination, never shared with an earlier revision */
    private static Pieces empty() {
        return new Pieces(new LinkedHashMap<>(),new LinkedHashMap<>(),new HashSet<>(),new LinkedHashMap<>(),new LinkedHashMap<>());
    }

    /** Copy the current location and any private quantity.
     * @param id changed or newly visible piece
     * @param source replacement values */
    private void insert(String id,Frame source) {
        types.put(id,source.types().get(id));
        if (source.ground().containsKey(id)) ground.put(id,source.ground().get(id));
        if (source.inventory().contains(id)) inventory.add(id);
        if (source.amounts().containsKey(id)) amounts.put(id,source.amounts().get(id));
        if (source.groundGrades().containsKey(id)) groundGrades.put(id,source.groundGrades().get(id));
    }

    /** Remove the old location before assigning a new one.
     * @param id previously released piece */
    private void erase(String id) {
        types.remove(id);
        ground.remove(id);
        inventory.remove(id);
        amounts.remove(id);
        groundGrades.remove(id);
    }

    /** Compare every visible piece against its last release.
     * @param prior previous base or null
     * @param current personal release
     * @return replacement rows only */
    public static Pieces changes(Pieces prior,Frame current) {
        if (prior==null) return of(current);
        var delta=empty();
        for (var entry:current.types().entrySet()) {
            String id=entry.getKey();
            if (!entry.getValue().equals(prior.types().get(id))
                    || !Objects.equals(prior.ground().get(id),current.ground().get(id))
                    || !Objects.equals(prior.amounts().get(id),current.amounts().get(id))
                    || prior.groundGrades().get(id)!=current.groundGrades().get(id)
                    || prior.inventory().contains(id)!=current.inventory().contains(id)) delta.insert(id,current);
        }
        return delta;
    }

    /** Check whether the piece flag must be present.
     * @param prior previous base or null
     * @param retired withdrawals from this view
     * @return true for a full replacement or at least one changed piece */
    public boolean changed(Pieces prior,List<String> retired) {
        return prior==null || !types.isEmpty() || !retired.isEmpty();
    }

    /** Check both sides of a transfer for a change to the bag.
     * @param prior previous base or null
     * @param retired IDs leaving every location
     * @return whether the private carried set has a replacement or withdrawal */
    public boolean bag(Pieces prior,List<String> retired) {
        if (prior==null || !inventory.isEmpty()) return true;
        for (var id:types.keySet()) if (prior.inventory().contains(id)) return true;
        for (var id:retired) if (prior.inventory().contains(id)) return true;
        return false;
    }

    /** Reject orphan equipment, overlapping locations and quantities outside private holdings.
     * @param actors reconstructed observations
     * @return whether all rows have exactly one authorised use */
    private boolean valid(List<Actor> actors) {
        if (actors.size()>ACTORS || types.size()>LIMIT || ground.size()>129 || inventory.size()>256) return false;
        // An outline can also be the beacon. Never disclose which outline is a light.
        if (ground.size()==129 && ground.keySet().stream().noneMatch(key->key.startsWith("view-")
                && ("light".equals(types.get(key)) || "outline".equals(types.get(key))))) return false;
        int located=ground.size()+inventory.size();
        int personal=inventory.size();
        var worn=new HashSet<String>();
        for (var actor:actors) for (var id:actor.equipped()) {
            if (!types.containsKey(id) || ground.containsKey(id) || inventory.contains(id)
                    || actor.observation()!=0 && amounts.containsKey(id)) return false;
            if (actor.observation()==0 && ++personal>256) return false;
            worn.add(id);
        }
        return types.size()==located+worn.size();
    }

    /** Apply all locations atomically after checking the withdrawal list.
     * @param prior previous base or null on replacement
     * @param change wire message
     * @param actors reconstructed observations
     * @return complete personal frame or null on a broken base */
    public static Frame apply(Frame prior,Play change,List<Actor> actors) {
        var data=change.frame();
        var removed=change.retired();
        var rows=of(data);
        var base=prior==null?null:of(prior);
        if (change.items()!=rows.changed(base,removed)
                || change.bag()!=rows.bag(base,removed)
                || !rows.types.keySet().containsAll(rows.ground.keySet())
                || !rows.types.keySet().containsAll(rows.inventory)
                || !rows.types.keySet().containsAll(rows.amounts.keySet())) return null;
        for (var id:rows.ground.keySet()) if (rows.inventory.contains(id) || rows.amounts.containsKey(id)) return null;
        Pieces result;
        if (prior==null) {
            if (!removed.isEmpty()) return null;
            result=rows;
        } else if (!change.items()) result=of(prior);
        else {
            result=empty();
            result.types.putAll(prior.types());
            result.ground.putAll(prior.ground());
            result.inventory.addAll(prior.inventory());
            result.amounts.putAll(prior.amounts());
            result.groundGrades.putAll(prior.groundGrades());
            for (var id:removed) {
                if (!result.types.containsKey(id) || rows.types.containsKey(id)) return null;
                result.erase(id);
            }
            for (var id:rows.types.keySet()) {
                result.erase(id);
                result.insert(id,data);
            }
        }
        if (!result.valid(actors)) return null;
        return new Frame(data.revision(),actors,result.ground,result.types,result.inventory,
                data.gait(),data.notice(),data.replyId(),result.amounts,result.groundGrades);
    }
}
