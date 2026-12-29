package org.jadv.client;

import java.util.ArrayList;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Command;

/** Compare actual command latencies and deliveries separately from scheduled local observations. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class StreamSamples {
    /** Age at the observation point, not the age of the server simulation. */
    private final LoadTimes ages=new LoadTimes();
    /** Completed input latency from the planned time. */
    private final ArrayList<Long> due=new ArrayList<>();
    /** Completed input latency from actual dispatch. */
    private final ArrayList<Long> dispatched=new ArrayList<>();
    /** Per-socket starting counters. */
    private AccountConnection.Statistics start;
    /** Additive counters spanning reconnection. */
    private long requests,sent,received,applied,rebuilds,withdrawals;
    /** Peak overlapping requests, charged bytes and writer delay in nanoseconds. */
    private long peak,retained,wait;

    /** Mark the first counters for a connection.
     * @param socket newly observed device */
    void begin(AccountConnection socket) { start=socket.statistics(); }

    /** Accumulate this connection before replacing it or ending the run.
     * @param socket device before disconnection or end of measurement */
    void end(AccountConnection socket) {
        var end=socket.statistics();
        requests+=end.requests()-start.requests();
        sent+=end.sent()-start.sent();
        received+=end.received()-start.received();
        applied+=end.applied()-start.applied();
        rebuilds+=end.rebuilds()-start.rebuilds();
        withdrawals+=end.withdrawals()-start.withdrawals();
        peak=Math.max(peak,end.peak());
        wait=Math.max(wait,end.maximumWait());
    }

    /** Sample reconstruction age and measure actual input separately.
     * @param socket current endpoint
     * @param action submitted input or null on passive observation
     * @param planned scheduled instant
     * @param before actual dispatch
     * @param after validated completion
     * @param age nanoseconds since application at the start of this observation */
    void record(AccountConnection socket,Command action,long planned,long before,long after,long age) {
        var snapshot=socket.statistics();
        retained=Math.max(retained,snapshot.retained());
        if (age>=0) ages.add(age);
        if (action!=null) {
            due.add(after-planned);
            dispatched.add(after-before);
        }
    }

    /** Summarise activity without including names or credentials.
     * @param index anonymous test participant
     * @return command and output diagnostics independent of observation rate */
    String report(int index) {
        return "flow="+index+" requests="+requests+" sent="+sent+" received="+received+" applied="+applied
                +" rebuilds="+rebuilds+" withdrawals="+withdrawals+" peak="+peak+" retained="+retained+" waitNs="+wait
                +" actions="+due.size()+" due=["+PollWindow.distribution(due)+"] dispatch=["+PollWindow.distribution(dispatched)
                +"] age=["+ages.report()+"]";
    }
}
