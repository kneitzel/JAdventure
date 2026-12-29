package org.jadv.client;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.connection.LocalGameCertificate;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;

/** JADV-176, JADV-178, JADV-192. Personal hunt delivery over separate ordinary game sockets. */
public final class GroupHuntCheck {
    private static final String ALDERWELL = "authored-0ae55775-95a5-5730-93e8-abb1c10b09ef";
    private static final Point NORTH_OF_HOUSES = new Point(28,56.5);
    private static final List<Point> MEADOW = List.of(new Point(45,54.5), new Point(43.5,57.5), new Point(41.5,57.5),
            new Point(39.5,57.5), new Point(37.5,57.5), new Point(35.5,57.5));
    private final List<Visitor> visitors = new ArrayList<>();
    private final URI endpoint;
    private final LocalGameCertificate certificate;
    private final Path evidence;
    private final List<String> relations=new ArrayList<>(List.of("round\tseat\trole\txp\tclaim\treceipt"));
    private final List<String> rolls=new ArrayList<>(List.of("round\tseat\tears"));

    /** @param args loopback port, private evidence directory and optional Compose certificate
     * @throws Exception on a failed exchange or untrusted TLS endpoint */
    public static void main(String[] args) throws Exception {
        require(args.length==2 || args.length==3,"loopback port, evidence directory and optional certificate required");
        AccountCheck.loopback(args[0]);
        String scheme=args.length==3?"wss":"ws";
        var endpoint=AccountConnection.endpoint(scheme+"://127.0.0.1:"+Integer.parseInt(args[0]));
        var certificate=args.length==3?LocalGameCertificate.read(endpoint,Path.of(args[2])):null;
        var probe=new GroupHuntCheck(endpoint,certificate,Path.of(args[1]));
        try {
            probe.check();
        } finally {
            probe.visitors.forEach(Visitor::close);
        }
    }

    private GroupHuntCheck(URI endpoint, LocalGameCertificate certificate, Path evidence) {
        this.endpoint = endpoint;
        this.certificate = certificate;
        this.evidence = evidence;
    }

    private void check() throws Exception {
        for (int i = 0; i < MEADOW.size(); i++) {
            var visitor = new Visitor(i);
            visitors.add(visitor);
            visitor.connect();
            visitor.acceptSoup();
        }
        var hunter = visitors.getFirst();
        var members = visitors.subList(0, 5);
        var outside = visitors.getLast();
        for (var member : members.subList(1, members.size())) hunter.invite(member);
        require(rows(hunter.social("members", data("action", "read")), "members").size() == 5, "five admitted members");
        require(rows(outside.social("not-grouped", data("action", "read")), "members").isEmpty(), "onlooker stayed out");
        for (var visitor : visitors) {
            visitor.go(NORTH_OF_HOUSES);
            visitor.go(MEADOW.get(visitor.index));
        }
        System.out.println("GROUP_HUNT_WIRE_STAGE authenticated=6 active-quests=6 party=5 positioned=true");
        var contributor = members.get(1);
        var nearby = members.get(2);
        var known = contributor.findHare();
        var hunterView = hunter.sameHare(known);
        contributor.confirmNonlethal(known);
        contributor.close();
        hunter.membership(contributor, false);
        hunter.strike("attack", hunter.injured(hunterView));
        System.out.println("GROUP_HUNT_WIRE_STAGE first=attacking nonlethal-contribution=true member=absent");
        harvest(1, members, hunter, contributor, null, outside);
        System.out.println("GROUP_HUNT_ABORT role=contributor nonlethal=confirmed offline-barrier=observed reward=retained pickup=once");

        var secondHunter=members.get(3);
        secondHunter.go(new Point(46,56.5));
        nearby.close();
        secondHunter.membership(nearby, false);
        secondHunter.strike("attack", secondHunter.findHare());
        harvest(2, members, secondHunter, nearby, nearby, outside);
        System.out.println("GROUP_HUNT_ABORT role=proximity-only contribution=none offline-barrier=observed reward=denied");

        require(visitors.stream().map(visitor -> visitor.run).distinct().count() == visitors.size(), "six distinct quest runs");
        for (var visitor : visitors) visitor.checkAndSave();
        Files.write(evidence.resolve("relations.tsv"), relations);
        Files.write(evidence.resolve("rolls.tsv"), rolls);
        System.out.println("GROUP_HUNT_WIRE live=6 first-recipients=5 second-recipients=4 receipts=9 outsider=denied");
    }

    /** Observe the victory while the chosen socket is absent. Only then reconnect it for private delivery or refusal. */
    private void harvest(int round,List<Visitor> members,Visitor hunter,Visitor absent,Visitor denied,Visitor outsider)
            throws Exception {
        hunter.receiveFind(round, true);
        String attempt=hunter.attempt;
        hunter.membership(absent,false);
        absent.reconnect();
        hunter.membership(absent,true);
        var finds=new java.util.HashSet<String>();
        for (var member:members) {
            if (member==denied) {
                member.noFind(attempt);
                relations.add(round+"\t"+member.index+"\tdisconnected-nearby\t0\t0\t0");
                continue;
            }
            if (member!=hunter) member.receiveFind(round, round==1 && member!=absent);
            require(attempt.equals(member.attempt),"one shared hunt attempt");
            require(finds.add(member.find),"each award has a separate owned find");
            member.collect();
            member.close();
            member.reconnect();
            member.recover(round);
            String role=round==1 && member==absent?"disconnected-contributor"
                    :member==hunter?"finisher":"nearby";
            relations.add(round+"\t"+member.index+"\t"+role+"\t2\t1\t1");
            rolls.add(round+"\t"+member.index+"\t"+member.ears);
        }
        outsider.noFind(attempt);
        relations.add(round+"\t"+outsider.index+"\tcontrol\t0\t0\t0");
        require(finds.size()==(denied==null?5:4),"exact authorized audience");
    }

    private static void require(boolean passed, String stage) {
        if (!passed) throw new AssertionError(stage);
    }

    private static boolean rewardNotice(Struct row) {
        return "SYSTEM".equals(text(row, "channel")) && text(row, "body").startsWith("Belohnung · ");
    }

    private static boolean flag(Struct record, String field) {
        return record.containsFields(field) && record.getFieldsOrThrow(field).getBoolValue();
    }

    private static String key() { return UUID.randomUUID().toString(); }

    private record Reply(String stage, AccountPacket packet) {}

    private final class Visitor {
        private final int index;
        private final String name;
        private final String password = key();
        private final List<Reply> received = new ArrayList<>();
        private final List<String> resumeKeys = new ArrayList<>();
        private final List<String> privateKeys = new ArrayList<>();
        private AccountConnection socket;
        private UUID hero;
        private String run;
        private String attempt;
        private String find;
        private String request;
        private int ears;
        private int awards;
        private int collected;
        private final java.util.Set<String> attempts=new java.util.HashSet<>();

        Visitor(int index) {
            this.index = index;
            this.name = List.of("Aster", "Birke", "Ceder", "Dorne", "Erle", "Farne").get(index);
        }

        void connect() throws Exception {
            openSocket();
            require("registered".equals(socket.send("register", name, password, "", "").operation()), stage("register"));
            var account = socket.send("login", name, password, "", "");
            checkAccount(account);
            var roster = socket.send("create", Roster.command(name, "human", null).choose("mage"));
            require("roster".equals(roster.operation()) && roster.roster().heroes().size() == 1, stage("create character"));
            hero = roster.roster().heroes().getFirst().id();
            var entered = socket.send("enter", Roster.command("", "", hero));
            require("roster".equals(entered.operation()), stage("enter world"));
            openView(entered.roster());
        }

        void reconnect() throws Exception {
            openSocket();
            String credential = resumeKeys.getLast();
            long deadline = deadline(5);
            do {
                var account = socket.send("resume", "", "", "", credential);
                if ("account".equals(account.operation())) {
                    checkAccount(account);
                    openView(account.roster());
                    return;
                }
                require("resync".equals(account.operation()) || "expired".equals(account.operation()), stage("resume denied"));
                Thread.sleep(80);
            } while (System.nanoTime() < deadline);
            throw new AssertionError(stage("resume on replacement socket"));
        }

        private void openSocket() throws IOException {
            socket = new AccountConnection(endpoint, true, certificate);
            require("ready".equals(socket.send("hello").operation()), stage("handshake"));
        }

        private void checkAccount(AccountPacket account) {
            require("account".equals(account.operation()) && !account.wizard() && !account.token().isBlank(), stage("ordinary account"));
            resumeKeys.add(account.token());
        }

        private void openView(Roster roster) throws Exception {
            require(hero.equals(roster.selected()) && ALDERWELL.equals(roster.level()), stage("enter authored settlement"));
            require("frame".equals(socket.send("frame").operation()), stage("initial game stream"));
            awaitView(actors -> own(actors) != null, "personal frame");
        }

        void acceptSoup() throws Exception {
            require(!flag(tools("manual-loot", data("action", "lootPreference", "automatic", false)), "automatic"),
                    stage("set manual loot"));
            go(new Point(28,60.5));
            var visible = awaitView(actors -> cook(actors) != null, "see cook");
            String reference = Long.toString(cook(visible).reference());
            var offer = tools("cook-menu", data("action", "cook", "mode", "menu", "reference", reference));
            require(!text(offer, "key").isEmpty(), stage("cook invitation"));
            var choice = tools("cook-preview", data("action", "cook", "mode", "preview", "reference", reference,
                    "id", "accept", "key", text(offer, "key")));
            var accepted = tools("cook-confirm", data("action", "cook", "mode", "confirm", "reference", reference,
                    "key", text(choice, "key")));
            run = UUID.fromString(text(accepted, "run")).toString();
        }

        void invite(Visitor member) throws IOException {
            social("invite-" + member.index, data("action", "invite", "name", member.name));
            var offers = rows(member.social("offer", data("action", "read")), "offers");
            require(offers.size() == 1, member.stage("one invitation"));
            member.social("accept", data("action", "accept", "key", text(offers.getFirst(), "key")));
        }

        void go(Point point) throws Exception {
            send(new Command("move", key(), "", point.x(), point.y()));
            awaitView(actors -> {
                var self = own(actors);
                return self != null && self.target() == null && distance(self, point) < .35;
            }, "arrive at " + point);
        }

        /** @return an ordinary level-one hare with full health in the personal observation */
        Actor findHare() throws Exception {
            return hare(awaitView(actors->hare(actors)!=null,"see a full level-one hare"));
        }

        /** @param other personally identified creature seen by the neighbouring participant
         * @return the corresponding target selected solely through our own observation */
        Actor sameHare(Actor other) throws Exception {
            var point=new Point(other.x(),other.y());
            Predicate<Actor> same=actor->fullHare(actor) && distance(actor,point)<1.5;
            return awaitView(actors->actors.stream().anyMatch(same),"identify the same hare")
                    .stream().filter(same).findFirst().orElseThrow();
        }

        /** @param intent ordinary single or repeated attack @param target exact personally actionable reference */
        void strike(String intent,Actor target) throws Exception {
            var action=socket.strike(new Command(intent,key(),Long.toString(target.reference()),0,0),
                    target,socket.invalidations());
            require(action!=null && !"error".equals(action.get(7,TimeUnit.SECONDS).operation()),stage("start "+intent));
        }

        /** Stop after the first observed positive, nonlethal contribution rather than after a button press. */
        void confirmNonlethal(Actor target) throws Exception {
            for (int tries=0; tries<4; tries++) {
                strike("once",target);
                long until=deadline(4);
                do {
                    var current=observed(target);
                    require(current!=null && current.inspection()!=null && current.inspection().lifePercent()>0,
                            stage("same living hare after a single blow"));
                    if (current.inspection().lifePercent()<100) return;
                    Thread.sleep(60);
                } while (System.nanoTime()<until);
            }
            throw new AssertionError(stage("no confirmed nonlethal contribution"));
        }

        /** @param target original local observation @return the same still-actionable injured NPC */
        Actor injured(Actor target) throws Exception {
            return awaitView(actors->actors.stream().anyMatch(actor->target.key().equals(actor.key())
                    && actor.harmfulTarget() && actor.inspection()!=null && actor.inspection().lifePercent()<100),
                    "recognize the contributor's still living hare").stream()
                    .filter(actor->target.key().equals(actor.key())).findFirst().orElseThrow();
        }

        private Actor observed(Actor target) {
            var latest=socket.latest();
            if (latest==null || latest.play()==null || latest.play().frame()==null) return null;
            return latest.play().frame().actors().stream().filter(actor->target.key().equals(actor.key())).findFirst().orElse(null);
        }

        /** Confirm the authoritative game view changed for the exact member before starting or claiming a hunt. */
        void membership(Visitor member,boolean online) throws Exception {
            long until=deadline(7);
            do {
                var response=socket.social(data("action","read"));
                var members=rows(good(response,"member status"),"members");
                require(members.size()==5,stage("group still has five seats"));
                var row=members.stream().filter(entry->member.name.equals(text(entry,"name"))).findFirst().orElseThrow();
                String state=text(row,"state");
                if (online?"Online".equals(state):List.of("Getrennt","Reserviert").contains(state)) {
                    remember("member-status-"+member.index+"-"+(online?"online":"absent"),response);
                    return;
                }
                Thread.sleep(80);
            } while (System.nanoTime()<until);
            throw new AssertionError(stage("no membership barrier for "+member.name));
        }

        /** Check exact amounts for the naturally drawn level one opponent. Disconnected recipients read durable awards. */
        void receiveFind(int round,boolean expectNotice) throws Exception {
            long until=deadline(48);
            do {
                var packet=socket.belongings(data("action","loot"));
                var loot=good(packet,"loot");
                var items=rows(loot,"items").stream().filter(item->flag(item,"quest")).toList();
                if (!items.isEmpty()) {
                    remember("loot-"+round,packet);
                    require(items.size()==1,stage("one personal quest find"));
                    var history=rows(loot,"history");
                    require(history.size()==awards+1,stage("one new personal payout"));
                    var earned=history.stream().filter(row->!attempts.contains(text(row,"attempt"))).findFirst().orElseThrow();
                    require(text(earned,"line").startsWith("Stufe 1 · 0 Kupfer · 2 Erfahrung · "),stage("exact award amounts"));
                    attempt=UUID.fromString(text(earned,"attempt")).toString();
                    require(attempts.add(attempt),stage("one durable award per fight"));
                    awards++;
                    find=UUID.fromString(text(items.getFirst(),"key")).toString();
                    privateKeys.add(find);
                    ears=index(items.getFirst(),"quantity");
                    require(ears==1 || ears==2,stage("authored hare-ear roll"));
                    if (expectNotice && round==1) receiveNotice();
                    return;
                }
                Thread.sleep(100);
            } while (System.nanoTime()<until);
            throw new AssertionError(stage("ordinary hunt did not deliver a personal find in round "+round));
        }

        private void receiveNotice() throws Exception {
            long deadline = deadline(4);
            do {
                var packet = socket.social(data("action", "read"));
                long count = rows(good(packet, "reward notice"), "messages").stream()
                        .filter(GroupHuntCheck::rewardNotice).count();
                require(count <= 1, stage("duplicate private reward notice"));
                if (count == 1) {
                    remember("reward-notice", packet);
                    return;
                }
                Thread.sleep(100);
            } while (System.nanoTime() < deadline);
            throw new AssertionError(stage("private reward notice missing"));
        }

        void noFind(String foreignAttempt) throws IOException {
            var loot=tools("excluded-loot",data("action","loot"));
            require(rows(loot,"history").size()==awards && rows(loot,"history").stream()
                    .noneMatch(row->foreignAttempt.equals(text(row,"attempt")))
                    && rows(loot,"items").stream().noneMatch(row->flag(row,"quest")),stage("no new private reward"));
            if (awards==0) require(rows(social("excluded-notices",data("action","read")),"messages").stream()
                    .noneMatch(GroupHuntCheck::rewardNotice),stage("no group reward notification"));
            var book=tools("excluded-book",data("action","journal"));
            var held=book.containsFields("questItems")?rows(book,"questItems"):List.<Struct>of();
            require(collected==0?held.isEmpty():held.size()==1 && run.equals(text(held.getFirst(),"run"))
                    && index(held.getFirst(),"units")==collected,stage("no new quest credit"));
            var foreign=socket.belongings(data("action","loot","attempt",foreignAttempt));
            require("error".equals(foreign.operation()),stage("foreign new attempt denied"));
            remember("foreign-attempt-denied",foreign);
        }

        void collect() throws IOException {
            request=key();
            privateKeys.add(request);
            require(flag(tools("collect",claim("collect")),"confirmed"),stage("collect own quest find"));
            collected+=ears;
        }

        void recover(int round) throws IOException {
            var receipt=tools("reconnected-receipt-"+round,claim("claimReceipt"));
            require(flag(receipt,"confirmed") && request.equals(text(receipt,"request"))
                    && attempt.equals(text(receipt,"attempt")) && find.equals(text(receipt,"item")),stage("exact receipt after reconnect"));
            var book=tools("reconnected-book-"+round,data("action","journal"));
            var held=rows(book,"questItems");
            require(held.size()==1 && run.equals(text(held.getFirst(),"run")) && collected==index(held.getFirst(),"units"),
                    stage("once-only persisted credit on own run"));
            var loot=tools("reconnected-loot-"+round,data("action","loot"));
            require(rows(loot,"history").size()==awards && rows(loot,"items").stream().noneMatch(row->flag(row,"quest")),
                    stage("no repeat reward or quest roll after reconnect"));
        }

        private Struct claim(String action) { return data("action", action, "item", find, "request", request, "attempt", attempt); }

        void checkAndSave() throws IOException {
            var folder = Files.createDirectory(evidence.resolve("connection-" + (index + 1)));
            for (int n = 0; n < received.size(); n++) {
                var reply = received.get(n);
                byte[] bytes = reply.packet().encode();
                var decoded = AccountPacket.decode(bytes, true);
                var body = decoded.message() + "\n" + decoded.special();
                for (var other : visitors) {
                    require(!body.contains(other.password) && other.resumeKeys.stream().noneMatch(body::contains),
                            stage("no credentials in capture"));
                    if (other != this) require(!body.contains(other.run) && other.privateKeys.stream().noneMatch(body::contains),
                            stage("no foreign quest run, find or receipt in " + reply.stage()));
                }
                Files.write(folder.resolve("%02d-%s.pb".formatted(n + 1, reply.stage())), bytes);
            }
        }

        private List<Actor> awaitView(Predicate<List<Actor>> check, String description) throws InterruptedException {
            long deadline = deadline(16);
            do {
                var latest = socket.latest();
                if (latest != null && latest.play() != null && latest.play().frame() != null) {
                    var actors = latest.play().frame().actors();
                    if (check.test(actors)) return actors;
                }
                Thread.sleep(60);
            } while (System.nanoTime() < deadline);
            var latest = socket.latest();
            String notice = latest == null || latest.play() == null || latest.play().frame() == null
                    ? "" : latest.play().frame().notice();
            throw new AssertionError(stage(description + " (" + notice + ")"));
        }

        private Actor cook(List<Actor> actors) {
            return actors.stream().filter(actor -> actor.serviceRole() == Actor.ServiceRole.COOK && actor.reference() > 0)
                    .findFirst().orElse(null);
        }

        private Actor own(List<Actor> actors) {
            return actors.stream().filter(actor -> actor.observation() == 0 && name.equals(actor.name())).findFirst().orElse(null);
        }

        private Actor hare(List<Actor> actors) {
            var self = own(actors);
            if (self == null) return null;
            var point = new Point(self.x(), self.y());
            return actors.stream().filter(GroupHuntCheck::fullHare)
                    .min(Comparator.comparingDouble(actor -> distance(actor, point))).orElse(null);
        }

        private void send(Command command) throws Exception {
            var next = socket.stream(command, null, socket.invalidations());
            require(next != null && !"error".equals(next.get(7, TimeUnit.SECONDS).operation()), stage("move intent"));
        }

        private Struct tools(String label, Struct query) throws IOException {
            var packet = socket.belongings(query);
            var body = good(packet, label);
            remember(label, packet);
            return body;
        }

        private Struct social(String label, Struct query) throws IOException {
            var packet = socket.social(query);
            var body = good(packet, label);
            remember(label, packet);
            return body;
        }

        private Struct good(AccountPacket reply, String label) {
            require(reply.special() != null && !"error".equals(reply.operation()), stage(label));
            return reply.special();
        }

        private void remember(String label, AccountPacket packet) {
            require(packet.login().isEmpty() && packet.password().isEmpty() && packet.replacement().isEmpty()
                    && packet.token().isEmpty(), stage("credential-free capture"));
            received.add(new Reply(label, packet));
        }

        private String stage(String description) { return "connection " + (index + 1) + " " + description; }

        void close() {
            if (socket != null) socket.close();
        }
    }

    /** @param actor observed body @return an actionable naturally drawn level one hare at full life */
    private static boolean fullHare(Actor actor) {
        return actor.animal()==AnimalAppearance.HARE && actor.harmfulTarget() && actor.inspection()!=null
                && actor.inspection().level()==1 && actor.inspection().lifePercent()==100;
    }

    private static long deadline(int seconds) { return System.nanoTime() + Duration.ofSeconds(seconds).toNanos(); }

    private static double distance(Actor actor, Point point) { return Math.hypot(actor.x() - point.x(), actor.y() - point.y()); }
}
