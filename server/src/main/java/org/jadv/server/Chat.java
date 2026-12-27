package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Party;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.jadv.protocol.Wizard.*;

/** Live communication serialized by Sessions. Delivery is consumed once and lost on a disconnect. */
final class Chat {
    /** SYSTEM has no client sending route. */
    enum Channel {
        /** Current party. */
        GROUP,
        /** Server notifications. */
        SYSTEM,
        /** Local speech. */
        SAY,
        /** Private message. */
        WHISPER
    }
    /** @param at creation time
     * @param sender authenticated character
     * @param name display sender
     * @param channel server-validated channel
     * @param body plain text
     * @param group original group for membership recheck */
    record Line(long at,UUID sender,String name,Channel channel,String body,UUID group) {}
    /** Recipient queues. */
    private final Map<UUID,ArrayDeque<Line>> pending=new HashMap<>();
    /** Sliding windows for senders. */
    private final Map<UUID,ArrayDeque<Long>> windows=new HashMap<>();
    /** Presence and membership. */
    private final Groups groups;
    /** Shared simulation. */
    private final java.util.function.Function<UUID,Party> current;
    /** Time source. */
    private final Clock clock;
    /** Operation-specific optional protocol. */
    private final ChatAudit audit;

    /** @param clock server clock
     * @param groups session authorities
     * @param party current world
     * @param audit private operator ledger */
    Chat(Clock clock,Groups groups,Party party,ChatAudit audit) {
        this(clock,groups,id->party,audit);
    }

    /** @param clock server clock
     * @param groups cross-level membership
     * @param current authoritative spatial lookup
     * @param audit private ledger */
    Chat(Clock clock,Groups groups,java.util.function.Function<UUID,Party> current,ChatAudit audit) {
        this.clock=clock;
        this.groups=groups;
        this.current=current;
        this.audit=audit;
    }

    /** @param id receiver
     * @param name sender display name
     * @return whether the receiver muted this name */
    boolean muted(UUID id,String name) {
        return groups.muted(id,name);
    }

    /** Drop expired queues and rate windows even without another delivery. */
    void expire() {
        long cutoff=clock.millis()-10_000;
        windows.values().removeIf(q->q.isEmpty() || q.getLast()<=cutoff);
        pending.values().removeIf(q->q.isEmpty() || q.getLast().at<=cutoff);
    }

    /** @param id character leaving the current transport */
    void disconnect(UUID id) { pending.remove(id); }

    /** Release all per-character state after permanent deletion.
     * @param id deleted character */
    void forget(UUID id) {
        disconnect(id);
        groups.forget(id);
        windows.remove(id);
    }

    /** @param id current character
     * @param request plain text or local ignore operation */
    void send(UUID id,Struct request) {
        var actor=groups.require(id);
        String target=text(request,"name").strip();
        if (target.length()>64) throw new IllegalArgumentException("Name zu lang.");
        if (!text(request,"action").equals("chat")) {
            if (!Set.of("ignore","unignore").contains(text(request,"action")))
                throw new IllegalArgumentException("Unbekannte Chataktion");
            if (target.isBlank()) throw new IllegalArgumentException("Name fehlt.");
            groups.ignore(id,Heroes.nameKey(target),text(request,"action").equals("ignore"));
            return;
        }
        var channel=Channel.valueOf(text(request,"channel"));
        String body=text(request,"body").strip();
        if (channel==Channel.SYSTEM || body.isBlank() || body.codePointCount(0,body.length())>500
                || body.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Bis zu 500 Textzeichen senden.");
        long now=clock.millis();
        var times=windows.computeIfAbsent(id,k->new ArrayDeque<>());
        while (!times.isEmpty() && times.getFirst()<=now-10_000) times.remove();
        if (times.size()>=5) throw new IllegalArgumentException("Höchstens fünf Nachrichten in zehn Sekunden.");
        times.add(now);
        var recipients=new HashSet<UUID>();
        UUID team=null;
        switch (channel) {
            case GROUP -> {
                var view=groups.view(id);
                if (view==null) throw new IllegalArgumentException("Keine Gruppe.");
                team=view.id();
                for (var member:view.members()) if (member.connected()) recipients.add(member.actor().id());
            }
            case SAY -> {
                var party=current.apply(id);
                var from=party.point(id);
                for (var candidate:party.within(from,Math.nextUp(20.0))) {
                    var p=party.point(candidate);
                    if (Math.hypot(p.x()-from.x(),p.y()-from.y())<=20 && groups.connected(candidate)
                            && party.view(candidate).actors().stream().anyMatch(a->a.name().equals(actor.name())))
                        recipients.add(candidate);
                }
            }
            case WHISPER -> {
                try {
                    var other=groups.named(target);
                    if (!muted(other.id(),actor.name())) recipients.add(other.id());
                } catch (IllegalArgumentException absent) { /* identical response for an unreachable target */ }
                recipients.add(id);
            }
            default -> throw new IllegalArgumentException("Kanal nicht verfügbar.");
        }
        recipients.removeIf(receiver->!receiver.equals(id) && muted(receiver,actor.name()));
        dispatch(new Line(now,id,actor.name(),channel,body,team),recipients);
    }

    /** @param id recipient
     * @param message trusted server notice */
    void system(UUID id,String message) {
        if (groups.connected(id)) dispatch(new Line(clock.millis(),id,"System",Channel.SYSTEM,message,null),Set.of(id));
    }

    /** @param id award recipient
     * @param summary released rewards without preferences or balance */
    void reward(UUID id,String summary) {
        var group=groups.view(id);
        if (group==null) { system(id,summary); return; }
        var recipients=new java.util.HashSet<UUID>();
        for (var member:group.members()) if (member.connected()) recipients.add(member.actor().id());
        dispatch(new Line(clock.millis(),id,group.name(id),Channel.GROUP,summary,group.id()),recipients);
    }

    /** @param line validated message
     * @param recipients authorized destinations */
    private void dispatch(Line line,Set<UUID> recipients) {
        audit.record(line,recipients.size());
        for (var recipient:recipients) {
            if (groups.remote(recipient)) {
                if (line.channel==Channel.GROUP || line.channel==Channel.WHISPER)
                    groups.forward(line.sender,recipient,line.channel.name(),line.body,List.of());
            } else enqueue(recipient,line);
        }
    }

    /** Consume live traffic only after local permission and mute checks.
     * @param recipient current local visit
     * @param line validated message */
    void enqueue(UUID recipient,Line line) {
        if (line.channel!=Channel.SYSTEM && !recipient.equals(line.sender) && muted(recipient,line.name)) return;
        var queue=pending.computeIfAbsent(recipient,k->new ArrayDeque<>());
        if (queue.size()>=32) queue.removeFirst();
        queue.addLast(line);
    }

    /** @param id authenticated recipient
     * @param status private response
     * @return only pending messages, without any recovery cursor */
    Struct deliver(UUID id,Struct status) {
        var incoming=pending.remove(id);
        var rows=new ArrayList<Struct>();
        if (incoming!=null) for (var line:incoming) {
            if (line.at+10_000<=clock.millis() || line.group!=null && !line.group.equals(groups.identity(id))) continue;
            if (line.channel!=Channel.SYSTEM && !id.equals(line.sender) && muted(id,line.name)) continue;
            rows.add(data("channel",line.channel.name(),"name",line.name,"body",line.body));
        }
        return status.toBuilder().putAllFields(data("messages",rows,"logging",audit.notice()).getFieldsMap()).build();
    }
}
