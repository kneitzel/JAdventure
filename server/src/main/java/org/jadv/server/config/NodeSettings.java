package org.jadv.server.config;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Approved routes and explicit replacement policies. Only the local configuration can authorise a peer or a destination.
 * @param self operator-approved local identity
 * @param name display name without credentials
 * @param peers all approved server identities including this process
 * @param routes every public or simulation-only assignment by route
 * @param automatic routes open to competing offers
 * @param key local PKCS12 identity
 * @param trust PKCS12 containing exactly the approved leaf certificates
 */
public record NodeSettings(Node self,String name,Map<UUID,Node> peers,Map<String,Node> routes,Set<String> automatic,Path key,Path trust) {
    /** One fixed route. The public socket and private API have separate listeners.
     * @param id stable operator identity
     * @param zone shared level
     * @param game public socket base
     * @param internal mutually authenticated server base */
    public record Node(UUID id,String zone,URI game,URI internal) {}

    /** Read a complete service deployment, including all mandatory secret references.
     * @param settings validated general settings
     * @return fixed local and remote addresses
     * @throws IllegalArgumentException on incomplete or conflicting routes */
    public static NodeSettings read(ServerSettings settings) {
        var env=settings.getValues();
        try {
            var peers=new HashMap<UUID,Node>();
            var zones=new java.util.HashSet<String>();
            var addresses=new java.util.HashSet<URI>();
            for (var entry:env.get("JADV_FIXED_ZONES").split(";",-1)) {
                var n=add(entry,peers,addresses);
                if (!Set.of(ServerSettings.FRONTIER,"drachenwiese").contains(n.zone) || !zones.add(n.zone)) throw invalid();
            }
            var routes=new HashMap<String,Node>();
            for (var peer:peers.values()) routes.put(peer.zone,peer);
            var automatic=new java.util.HashSet<String>();
            if (env.containsKey("JADV_REPLICAS")) {
                for (var entry:env.get("JADV_REPLICAS").split(";",-1)) {
                    var n=add(entry,peers,addresses);
                    if (!zones.contains(n.zone) || peers.size()>16) throw invalid();
                    automatic.add(n.zone);
                }
            }
            var self=peers.get(uuid(env.get("JADV_SERVER_ID")));
            String name=env.get("JADV_SERVER_NAME");
            if (self==null || automatic.contains(self.zone) && settings.getRoles().contains(ServerSettings.Role.SIMULATION)
                    && !settings.getRoles().contains(ServerSettings.Role.LOGIN) || name==null || !name.matches("[\\p{L}0-9 ._-]{1,60}")
                    || self.game.getPort()!=Integer.parseInt(env.get("JADV_PORT"))
                    || self.internal.getPort()==self.game.getPort()
                    || self.internal.getPort()==Integer.parseInt(env.get("JADV_WEB_PORT"))
                    || !env.containsKey("JADV_INTERNAL_KEY_PASSWORD") || !env.containsKey("JADV_INTERNAL_TRUST_PASSWORD")
                    || env.containsKey("JADV_REGISTRY_USER")!=env.containsKey("JADV_REGISTRY_PASSWORD")
                    || env.containsKey("JADV_REGISTRY_USER") && !env.containsKey("JADV_REGISTRY_URL")) throw invalid();
            if (env.containsKey("JADV_RESIDENTS")) {
                for (var extra:env.get("JADV_RESIDENTS").split(",",-1)) {
                    var pair=extra.split("@",-1);
                    if (pair.length!=2) throw invalid();
                    boolean any=pair[1].startsWith("auto:");
                    var home=any?pair[1].substring(5):pair[1];
                    if (!zones.contains(home) || !any && automatic.contains(home)
                            || !pair[0].matches("(drachenwiese|grenzland)/[a-z][a-z0-9-]{0,30}")
                            || pair[0].endsWith("/public") || routes.put(pair[0],routes.get(home))!=null || routes.size()>10)
                        throw new IllegalArgumentException("JADV_RESIDENTS");
                    if (any) automatic.add(pair[0]);
                }
            }
            return new NodeSettings(self,name,Map.copyOf(peers),Map.copyOf(routes),Set.copyOf(automatic),Path.of(env.get("JADV_INTERNAL_KEY")),
                    Path.of(env.get("JADV_INTERNAL_TRUST")));
        } catch (IllegalArgumentException | NullPointerException malformed) { throw invalid(); }
    }

    /** Register a unique pinned identity and both endpoints.
     * @param entry operator-supplied route
     * @param peers previously accepted identities
     * @param addresses previously accepted origins
     * @return validated host
     * @throws IllegalArgumentException on a duplicate or malformed endpoint */
    private static Node add(String entry,Map<UUID,Node> peers,Set<URI> addresses) {
        var fields=entry.split(",",-1);
        if (fields.length!=4) throw invalid();
        var n=new Node(uuid(fields[1]),fields[0],address(fields[2],false),address(fields[3],true));
        if (peers.put(n.id,n)!=null || !addresses.add(n.game) || !addresses.add(n.internal)) throw invalid();
        return n;
    }

    /** Check local policy independently of any address in the directory.
     * @param route persistent playthrough
     * @param node local allowlist entry
     * @return whether the host may ever serve the route */
    public boolean allows(String route,Node node) {
        return node!=null && (node.equals(routes.get(route))
                || automatic.contains(route) && (resident(route) || node.zone.equals(route)));
    }

    /** Compare the entire replacement policy, including the original fixed choice, across hosts.
     * @param route enrolled instance
     * @return deterministic non-secret policy */
    public String policy(String route) {
        return routes.get(route).id+"|"+automatic.contains(route)+"|"+peers.values().stream()
                .filter(node->allows(route,node)).map(node->node.id+"|"+node.zone+"|"+node.game+"|"+node.internal)
                .sorted().collect(java.util.stream.Collectors.joining("|"));
    }

    /** Require canonical UUIDs for certificate aliases as well as operator input.
     * @param value textual identity
     * @return unique stable identity
     * @throws IllegalArgumentException on a non-canonical identity */
    public static UUID uuid(String value) {
        var id=UUID.fromString(value);
        if (!id.toString().equals(value)) throw invalid();
        return id;
    }

    /** Require an origin without embedded secrets, paths or query parameters.
     * @param value supplied origin
     * @param internal true for the internal port
     * @return validated origin
     * @throws IllegalArgumentException on malformed or unprotected addresses */
    private static URI address(String value,boolean internal) {
        var uri=URI.create(value);
        if (uri.getHost()==null || uri.getRawUserInfo()!=null || !uri.getRawPath().isEmpty()
                || uri.getPort()<1 || uri.getPort()>65535 || uri.getRawQuery()!=null || uri.getRawFragment()!=null)
            throw invalid();
        if (internal ? !"https".equals(uri.getScheme()) : !"wss".equals(uri.getScheme())
                && !("ws".equals(uri.getScheme()) && Set.of("127.0.0.1","[::1]","localhost").contains(uri.getHost())))
            throw invalid();
        return uri;
    }

    /** Report invalid settings without echoing their contents.
     * @return operator diagnostic */
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("CLUSTER · JADV_FIXED_ZONES, JADV_REPLICAS, JADV_RESIDENTS, Server-ID, Ports und Schlüssel prüfen.");
    }

    /** @param route configured level and optional route suffix
     * @return whether the route has its own resident activation */
    public static boolean resident(String route) {
        var parts = route.split("/", 2);
        return parts.length == 2 && !parts[1].equals("public");
    }
}
