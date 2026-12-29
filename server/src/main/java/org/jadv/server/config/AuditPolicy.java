package org.jadv.server.config;

import java.util.EnumMap;
import java.util.Map;

/**
 * Preflight policy measured in milliseconds.
 * @param modes per-channel opt-in
 * @param metadata lifetime of message metadata
 * @param content lifetime of message bodies
 */
public record AuditPolicy(Map<Channel,Mode> modes,long metadata,long content) {
    /** SYSTEM has no client sending route. */
    public enum Channel {
        /** Current party. */
        GROUP,
        /** Server notifications. */
        SYSTEM,
        /** Local speech. */
        SAY,
        /** Private message. */
        WHISPER
    }

    /** Operator modes. */
    public enum Mode {
        /** Disable audit logging. */
        OFF,
        /** Record envelope data. */
        META,
        /** Include message text. */
        CONTENT
    }

    /**
     * Checks all channels without opening storage or disclosing values.
     * @param env operator configuration
     * @return immutable policy
     * @throws IllegalArgumentException on an invalid channel mode or period
     */
    public static AuditPolicy read(Map<String,String> env) {
        var modes=new EnumMap<Channel,Mode>(Channel.class);
        for (var channel:Channel.values()) {
            String key="JADV_CHAT_"+channel;
            try {
                modes.put(channel,Mode.valueOf(env.getOrDefault(key,"OFF")));
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException("Konfiguration prüfen · "+key);
            }
        }
        long metadata=period(env,"META",14);
        long content=period(env,"CONTENT",7);
        if (modes.containsValue(Mode.CONTENT) && content>metadata)
            throw new IllegalArgumentException("JADV_CHAT_CONTENT_DAYS überschreitet JADV_CHAT_META_DAYS");
        return new AuditPolicy(Map.copyOf(modes),metadata,content);
    }

    /**
     * Reads a retention period in whole days.
     * @param env startup options
     * @param key retention category
     * @param days default
     * @return bounded duration in milliseconds
     * @throws IllegalArgumentException outside the supported range
     */
    private static long period(Map<String,String> env,String key,int days) {
        String name="JADV_CHAT_"+key+"_DAYS";
        try {
            int value=Integer.parseInt(env.getOrDefault(name,""+days));
            if (value>=1 && value<=365) return value*86_400_000L;
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException(name);
        }
        throw new IllegalArgumentException(name);
    }
}
