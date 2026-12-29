package org.jadv.server.cluster;

import com.google.protobuf.Struct;

/** Outbound social messages, independent of the cluster transport. */
@FunctionalInterface
public interface SocialFeed {
    /** @param from sending activation
     * @param to receiving activation
     * @param body authorized public fields */
    void offer(Registry.Owner from,Registry.Owner to,Struct body);
}
