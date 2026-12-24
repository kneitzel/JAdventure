package org.jadv.client;

import com.google.protobuf.Struct;
import static org.jadv.protocol.Wizard.*;

/** Only read-only queries may outlive a game screen. Scoped to one character in one login. */
final class BookingChecks {
    /** Unacknowledged cart confirmation. */
    Struct cart;
    /** Unacknowledged gathering or forge unit. */
    Struct job;

    /** Initially no booking requires verification. */
    BookingChecks() {}

    /** @param request original intent before transport, on the application thread */
    void track(Struct request) {
        String action=text(request,"action");
        if (!java.util.Set.of("confirm","finish","gather").contains(text(request,"mode"))) return;
        String key=text(request,"key");
        switch (text(request,"mode")) {
            case "confirm" -> cart=data("action",action,"mode","receipt","key",key);
            case "finish" -> job=data("action",action,"mode","receipt","key",key,"unit",index(request,"unit"));
            case "gather" -> job=data("action",action,"mode","receipt","key",key);
            default -> { /* A query cannot replace an uncertain result. */ }
        }
    }
}
