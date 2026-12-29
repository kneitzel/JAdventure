package org.jadv.client.session;

import com.google.protobuf.Struct;

import static org.jadv.protocol.extension.Wizard.*;

/** Only read-only queries may outlive a game screen. Scoped to one character in one login. */
public final class BookingChecks {
    /** Unacknowledged cart confirmation. */
    Struct cart;

    /** @return unacknowledged cart confirmation */
    public Struct cart() { return cart; }
    /** Unacknowledged gathering or forge unit. */
    Struct job;

    /** @return unacknowledged gathering or forge unit */
    public Struct job() { return job; }

    /** Initially no booking requires verification. */
    public BookingChecks() {}

    /** Request the receipt without starting or cancelling work.
     * @param request active gathering task or forge unit
     * @return read-only query safe to retain across an uncertain cancellation */
    static Struct completion(Struct request) {
        return jobRequest(request,"receipt");
    }

    /** Correlate a cancellation or receipt with the correct work.
     * @param request active task
     * @param mode receipt or cancel
     * @return request scoped to the original gathering task or exact forge unit */
    static Struct jobRequest(Struct request,String mode) {
        String action=text(request,"action"),key=text(request,"key");
        return action.equals("workshop") ? data("action",action,"mode",mode,"key",key,"unit",index(request,"unit"))
                : data("action",action,"mode",mode,"key",key);
    }

    /** @param request original intent before transport, on the application thread */
    public void track(Struct request) {
        String action=text(request,"action");
        if (!java.util.Set.of("confirm","finish","gather").contains(text(request,"mode"))) return;
        String key=text(request,"key");
        switch (text(request,"mode")) {
            case "confirm" -> cart=data("action",action,"mode","receipt","key",key);
            case "finish","gather" -> job=completion(request);
            default -> { /* A query cannot replace an uncertain result. */ }
        }
    }
}
