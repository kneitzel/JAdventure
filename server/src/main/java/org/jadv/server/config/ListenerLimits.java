package org.jadv.server.config;

/** Common limits for internal and browser HTTP listeners. */
public final class ListenerLimits {
    /** Static operations only. */
    private ListenerLimits() {}

    /** Apply process-wide limits before either JDK HTTP server initializes. */
    public static void boundListeners() {
        System.getProperties().putIfAbsent("sun.net.httpserver.maxReqTime","10");
        System.getProperties().putIfAbsent("sun.net.httpserver.maxRspTime","10");
        System.getProperties().putIfAbsent("jdk.httpserver.maxConnections","64");
    }
}
