package org.jadv.server.simulation;

import de.jadventure.world.movement.Timings;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.jadv.server.operations.Orders;

/** A single activation's clock, bounded input and exclusive writer. Never calls gameplay under the mailbox monitor. */
public final class LevelLoop {
    /** Last completed cutoff. Never advanced by posting, deferring or merely beginning a turn. */
    private volatile Progress progress;

    /** The scheduler distinguishes a quiet interval from overdue or stalled work. */
    public enum Work {
        /** Quiet interval before the next timer. */
        IDLE,
        /** Last turn processed gameplay. */
        MOVING,
        /** Next timer has already fallen due. */
        DUE,
        /** No completion in ten due intervals. */
        STALLED
    }

    /** Clock and completion sequence from one publication.
     * @param due expected start of the next simulation turn
     * @param completed last successful step, zero during startup
     * @param idle no actors to accept intentions on the last completed turn */
    public record Progress(long due,long completed,boolean idle) {
        /** A tick remains due even on an empty map with internal timers.
         * @param now monotonic clock in nanoseconds
         * @return bounded process diagnostic */
        public Work state(long now) {
            if (now-due>=10*PERIOD) return Work.STALLED;
            if (now-due>=0) return Work.DUE;
            return idle?Work.IDLE:Work.MOVING;
        }
    }

    /** State and sequence taken from the same deadline without the writer lock.
     * @param state readiness of the next turn
     * @param completed last fully completed step */
    public record Observation(Work state,long completed) {}

    /** Use this scheduler's clock even for a controlled process or a paused observer.
     * @return bounded progress and current deadline assessment */
    public Observation observe() {
        var cutoff=progress;
        return new Observation(held?Work.IDLE:cutoff.state(time.getAsLong()),cutoff.completed);
    }

    /** Check the local admission deadline independently of the observer or the timer worker.
     * @return whether the simulation missed ten full intervals */
    public boolean stalled() { return !held && progress.state(time.getAsLong())==Work.STALLED; }

    /** Optional CPU time for the platform worker that owns a step. */
    private static final java.lang.management.ThreadMXBean CPU=java.lang.management.ManagementFactory.getThreadMXBean();
    /** Activation-local pressure history. */
    private final TurnBudget budget=new TurnBudget();
    /** Monotonic nanoseconds at the actual cutoff. */
    private long started;
    /** Worker CPU nanoseconds at cutoff, negative when unavailable. */
    private long cpuStart;
    /** Overdue steps beyond the current one. */
    private int excess;
    /** Time spent in the writer, excluding scheduling and waiting on the lifecycle fence. */
    private long cpuNanos;
    /** Number of steps with valid worker CPU time. */
    private long cpuSamples;
    /** Longest observed waiting time of any input at a batch cutoff. */
    private long longest;

    /** Restrict fresh entrants only after sustained pressure and renewed backlog.
     * @return true when a new character should retry later */
    synchronized boolean crowded() {
        return budget.getGrade()==TurnBudget.Grade.ESSENTIAL && deficit(time.getAsLong())>=4;
    }

    /** Check pressure independently from a hard safety barrier.
     * @param entry admission stage
     * @throws IllegalStateException if execution has stopped
     * @throws IllegalArgumentException if fresh entries must retry */
    synchronized void checkEntry(Worlds.Entry entry) {
        if (blocked()) throw new IllegalStateException("Simulation pausiert.");
        if (entry==Worlds.Entry.NEW && crowded()) throw new IllegalArgumentException("Gebiet ausgelastet.");
    }

    /** Skip speculative reads on catch-up even on an otherwise eligible step.
     * @param step one-based simulation step
     * @return whether the activation can preload terrain */
    boolean preload(long step) { return excess==0 && budget.preload(step); }

    /** One step of logical time in nanoseconds. */
    public static final long PERIOD=java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(de.jadventure.world.simulation.facade.Party.STEP_MILLIS);
    /** Maximum admitted operations across connections in a single activation. */
    static final int CAPACITY=256;
    /** Serializes steps with individual projections. Lifecycle operations use the process ownership fence. */
    private final ReentrantLock writer=new ReentrantLock(true);
    /** At most two views can precede a turn once its worker requests the writer lock. */
    private final java.util.concurrent.Semaphore projections=new java.util.concurrent.Semaphore(2,true);
    /** Monotonic time, including in deterministic scheduler tests. */
    private final LongSupplier time;
    /** One outstanding intention per authenticated connection. */
    private final Set<UUID> pending=new HashSet<>();
    /** A boundary marker may follow a previously accepted ordinary intention on the same connection. */
    private final java.util.Map<UUID,Ticket> crossings=new java.util.HashMap<>();
    /** Accepted sequence, unaffected by workstation thread scheduling after admission. */
    private final ArrayDeque<Input> queue=new ArrayDeque<>();
    /** Prior deadline plus one period, never based on the duration of a successful turn. */
    private long due;
    /** Start of the current catch-up allowance. */
    private long window;
    /** Number of steps dispatched in this window. */
    private int dispatched;
    /** Last accepted input and last begun logical step. */
    private long sequence,step;
    /** Worker releases, including explicit deferrals during a global pause. */
    private long releases,deferred;
    /** One posted or running task at a time. */
    private boolean scheduled;
    /** Temporary overload suspension or terminal loss of authority. */
    private boolean paused,closed;
    /** Operator suspension independent of overload recovery. */
    private volatile boolean held;

    /** Refuse fresh mutations while maintaining the ordinary ownership and shutdown rules.
     * @param hold true to pause, false to resume
     * @throws IllegalArgumentException on a stale or redundant transition */
    public synchronized void hold(boolean hold) {
        if (closed || held==hold) throw Orders.conflict();
        held=hold;
        while (!queue.isEmpty()) reject(queue.removeFirst());
        pending.clear();
        crossings.clear();
        due=time.getAsLong()+PERIOD;
        progress=new Progress(due,step,true);
        notifyAll();
    }

    /** Distinguish a live administrative suspension from overload or permanent retirement.
     * @return whether the operator suspended this level */
    public synchronized boolean held() { return held && !closed; }

    /** Read the existing three-window hysteresis without altering it.
     * @return whether the scheduler is shedding optional work */
    public boolean shedding() { return budget.getGrade()!=TurnBudget.Grade.NORMAL; }

    /** Inspect the actual recent timing distribution.
     * @param limit warning threshold in milliseconds
     * @return true if p95 exceeds the limit */
    public boolean expensive(int limit) { return work.exceeds(limit); }
    /** Peak number of waiting commands and most recent schedule deficit. */
    private int peak,behind;
    /** Read the last observed pressure without accessing the turn.
     * @return scheduling backlog at the last wake */
    public synchronized int backlog() { return behind; }
    /** Number of overload suspensions since creation. */
    private long pauses;
    /** Monotonic beginning of the previous live turn. */
    private long previous;
    /** Local step spacing and total work. */
    private final Timings spacing=new Timings(),work=new Timings();
    /** Scheduling delay for each started step. */
    private final Timings waits=new Timings();
    /** Waiting and working time for reader requests, counted separately. */
    private final Timings admission=new Timings(),projection=new Timings();

    /**
     * An admission returns its order before gameplay starts.
     * @param sequence monotonic admission number
     * @param target first eligible logical step
     * @param result settled after processing the accepted turn
     */
    public record Ticket(long sequence,long target,CompletableFuture<Void> result) {}

    /**
     * Work held until the acceptance cutoff.
     * @param connection opaque session identifier
     * @param ticket result reserved at admission
     * @param arrival monotonic admission instant in nanoseconds
     * @param operation validated again at execution
     * @param crossing whether this is a source-turn marker rather than player input
     */
    private record Input(UUID connection,Ticket ticket,long arrival,Runnable operation,boolean crossing) {}

    /**
     * Starts an independent execution grid.
     * @param time monotonic source independent of real-time game deadlines
     */
    public LevelLoop(LongSupplier time) {
        this.time=time;
        start();
    }

    /**
     * Establish the initial grid on construction or when taking over preloaded levels.
     * @throws IllegalStateException if any work is pending or execution has already begun
     */
    public synchronized void start() {
        if (scheduled || step!=0 || inputs()!=0 || closed) throw new IllegalStateException("Takt läuft.");
        window=time.getAsLong();
        due=window+PERIOD;
        progress=new Progress(due,0,true);
    }

    /**
     * Count missed deadlines without advancing the simulation.
     * @return outstanding real-time slots as of the supplied instant
     * @param now monotonic instant
     */
    private int deficit(long now) {
        return now-due<0?0:(int)Math.min(Integer.MAX_VALUE,1+(now-due)/PERIOD);
    }

    /**
     * Accept without waiting for another connection or the simulation.
     * @param connection session identifier
     * @param operation gameplay command with a final stay check
     * @return reserved result and order
     * @throws IllegalStateException if the activation or its input budget is unavailable
     */
    synchronized Ticket accept(UUID connection,Runnable operation) {
        return accept(connection,operation,()->true);
    }

    /** Check execution authority after obtaining the queue monitor.
     * @param connection session identity
     * @param operation pending input
     * @param executing current activation authority
     * @return ordered submission
     * @throws IllegalStateException on lost authority or exhausted capacity */
    public synchronized Ticket accept(UUID connection,Runnable operation,java.util.function.BooleanSupplier executing) {
        return accept(connection,operation,executing,false);
    }

    /** @param connection session identity @param operation work for the turn @param executing current authority
     * @param crossing whether an earlier ordinary intention may already be queued
     * @return exact reservation */
    private Ticket accept(UUID connection,Runnable operation,java.util.function.BooleanSupplier executing,boolean crossing) {
        long arrival=time.getAsLong();
        int lag=deficit(arrival);
        if (!executing.getAsBoolean() || closed || held || paused || lag>=10 || inputs()>=CAPACITY
                || crossings.containsKey(connection) || !crossing && !pending.add(connection))
            throw new IllegalStateException("Eingang gesperrt.");
        var ticket=new Ticket(++sequence,step+lag+1,new CompletableFuture<>());
        if (crossing) crossings.put(connection,ticket);
        queue.addLast(new Input(connection,ticket,arrival,operation,crossing));
        peak=Math.max(peak,inputs());
        return ticket;
    }

    /** Reserve the current turn for a normal crossing decision after effects have settled.
     * @param connection session identity
     * @return marker completed by the accepted source turn */
    synchronized Ticket acceptCrossing(UUID connection) {
        var marker=accept(connection,()->{},()->true,true);
        boundaries.merge(marker.target()+1,1,Integer::sum);
        return marker;
    }

    /** Release the next-turn fence and withdraw a marker that did not start.
     * @param marker exact crossing admission */
    synchronized void releaseCrossing(Ticket marker) {
        withdraw(input->input.ticket==marker);
        crossings.values().remove(marker);
        release(marker.target()+1);
    }

    /** Higher priority lifecycle decisions to settle before the ordinary input batch. */
    private final java.util.Map<Long,Integer> boundaries=new java.util.HashMap<>();

    /**
     * Use the same non-retroactive cutoff as an ordinary intention.
     * @return next eligible movement boundary
     * @throws IllegalStateException on overload or retirement
     */
    synchronized long hold() {
        int lag=deficit(time.getAsLong());
        if (closed || held || paused || lag>=10) throw new IllegalStateException("Eingang gesperrt.");
        long target=step+lag+1;
        boundaries.merge(target,1,Integer::sum);
        return target;
    }

    /**
     * Determine whether a lifecycle decision must now be settled or rejected.
     * @param target original logical step
     * @return true before its ordinary input phase or after retirement
     */
    synchronized boolean ready(long target) {
        return closed || held || paused || target<=step+1 && deficit(time.getAsLong())>0;
    }

    /**
     * Release one barrier after a definitive decision.
     * @param target logical step held by the coordinator
     */
    synchronized void release(long target) {
        boundaries.computeIfPresent(target,(key,count)->count==1?null:count-1);
    }

    /**
     * Reset the allowance only on a full elapsed interval.
     * @param now dispatch or execution instant for the catch-up budget
     */
    private void refresh(long now) {
        if (now-window>=PERIOD) {
            window+=((now-window)/PERIOD)*PERIOD;
            dispatched=0;
        }
    }

    /**
     * Reserves one worker slot. Early signals never advance the logical clock.
     * @return whether a worker is needed
     */
    private synchronized boolean reserve() {
        if (scheduled || closed || held) return false;
        long now=time.getAsLong();
        behind=deficit(now);
        if (behind>=10) {
            if (!paused) pauses++;
            paused=true;
            due=now+PERIOD;
            notifyAll();
            return false;
        }
        if (behind==0) return false;
        if (paused) {
            if (behind>1) { due=now+PERIOD; return false; }
            paused=false;
            due=now+PERIOD;
            notifyAll();
            return false;
        }
        refresh(now);
        if (dispatched>=2 || boundaries.containsKey(step+1)) return false;
        scheduled=true;
        return true;
    }

    /**
     * Run a turn without additional shared state, as in the serial reference.
     * @param workers bounded executor
     * @param advance local turn
     */
    public void wake(Executor workers,java.util.function.Consumer<Runnable> advance) {
        wake(workers,Runnable::run,advance);
    }

    /**
     * Posts at the tail of a bounded shared executor, including for catch-up.
     * @param workers bounded platform executor
     * @param guard verifies shared authority before consuming a batch
     * @param advance one turn, receiving the intention phase
     */
    public void wake(Executor workers,java.util.function.Consumer<Runnable> guard,
              java.util.function.Consumer<Runnable> advance) {
        if (!reserve()) return;
        try {
            workers.execute(()->{
                writer.lock();
                try { guard.accept(()->run(advance)); }
                finally {
                    synchronized (this) { scheduled=false; releases++; notifyAll(); }
                    writer.unlock();
                }
                wake(workers,guard,advance);
            });
        } catch (RejectedExecutionException full) {
            synchronized (this) { scheduled=false; notifyAll(); }
        }
    }

    /** Suspend the real-time schedule without consuming an input or a logical step. */
    public synchronized void defer() {
        deferred++;
        due=time.getAsLong()+PERIOD;
    }

    /**
     * Freeze the batch before deadlines. Reject a worker that sat in the pool through an outage.
     * @return eligible input in admission order, null if no step may start
     */
    private synchronized List<Input> begin() {
        long now=time.getAsLong();
        if (closed || held || deficit(now)>=10) return null;
        refresh(now);
        started=now;
        cpuStart=CPU.isCurrentThreadCpuTimeSupported()?CPU.getCurrentThreadCpuTime():-1;
        excess=Math.max(0,deficit(now)-1);
        longest=Math.max(longest,age(now));
        waits.record(now-due);
        dispatched++;
        due+=PERIOD;
        step++;
        var batch=new java.util.ArrayList<Input>();
        while (!queue.isEmpty() && queue.getFirst().ticket.target<=step) batch.add(queue.removeFirst());
        return batch;
    }

    /** Read the oldest queued request under the mailbox monitor.
     * @param now monotonic instant
     * @return age in nanoseconds, zero for an empty queue */
    private long age(long now) {
        return queue.isEmpty()?0:Math.max(0,now-queue.getFirst().arrival);
    }

    /** Measure only serial execution, after the lifecycle guard, including the final phase. */
    private synchronized void assess() {
        budget.record(started,time.getAsLong()-started,excess);
        if (cpuStart<0) return;
        long end=CPU.getCurrentThreadCpuTime();
        if (end>=cpuStart) {
            cpuNanos+=end-cpuStart;
            cpuSamples++;
        }
    }

    /**
     * Executes without holding the admission monitor. A failed step cannot publish a successful response.
     * @param advance simulation callback
     */
    private void run(java.util.function.Consumer<Runnable> advance) {
        var batch=begin();
        if (batch==null) return;
        var failures=new java.util.HashMap<Input,RuntimeException>();
        var ran=new java.util.concurrent.atomic.AtomicBoolean();
        boolean completed=false;
        try {
            advance.accept(()->{
                if (!ran.compareAndSet(false,true)) throw new IllegalStateException("Doppelte Ausführung.");
                for (var input:batch) {
                    try { input.operation.run(); }
                    catch (RuntimeException failure) { failures.put(input,failure); }
                }
            });
            progress=new Progress(due,step,!ran.get());
            completed=true;
        } catch (RuntimeException | Error failure) {
            if (!(failure.getCause() instanceof java.sql.SQLException)) close();
            throw failure;
        } finally {
            assess();
            synchronized (this) {
                for (var input:batch) releaseInput(input);
            }
            for (var input:batch) {
                var failure=failures.get(input);
                if (failure!=null) input.ticket.result.completeExceptionally(failure);
                else if (!completed || !ran.get() || closed()) reject(input);
                else input.ticket.result.complete(null);
            }
        }
    }

    /**
     * Withdraw only unstarted work. Never interpret a lost reply as a rollback.
     * @param connection revoked session
     */
    public synchronized void revoke(UUID connection) {
        withdraw(input->input.connection.equals(connection));
    }

    /**
     * Match the exact queued input without cancelling a later request on the same connection.
     * @param matches identity to revoke
     */
    private synchronized void withdraw(java.util.function.Predicate<Input> matches) {
        for (var iterator=queue.iterator();iterator.hasNext();) {
            var input=iterator.next();
            if (matches.test(input)) {
                iterator.remove();
                releaseInput(input);
                reject(input);
            }
        }
    }

    /** @param input exact queued or completed reservation */
    private void releaseInput(Input input) {
        if (!input.crossing) pending.remove(input.connection);
    }

    /**
     * Bound the caller even across indefinite storage suspension. Running writes settle independently.
     * @param ticket accepted operation
     * @param timeout maximum wait in milliseconds
     * @throws IllegalStateException on interruption, timeout or lost authority
     * @throws IllegalArgumentException on a refused game command
     * @throws SecurityException on revoked control
     */
    public void await(Ticket ticket,long timeout) {
        try {
            ticket.result.get(timeout,java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException("Auftrag abgebrochen.",failure);
        } catch (InterruptedException | java.util.concurrent.TimeoutException stopped) {
            withdraw(input->input.ticket==ticket);
            if (stopped instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Antwort ausstehend. Beleg prüfen.",stopped);
        }
    }

    /**
     * Give an overdue step priority over fresh views. Never wait here while holding a session or lifecycle lock.
     * @param read projection under the activation writer
     * @param <T> projection type
     * @return private result
     * @throws IllegalStateException if stopped or interrupted
     */
    public <T> T view(Supplier<T> read) {
        long start=time.getAsLong();
        try {
            synchronized (this) {
                // Yield once to due work. A continuous one-step deficit must not starve an older view.
                long observed=releases;
                while (!closed && !held && !paused && releases==observed && (scheduled || deficit(time.getAsLong())>0)) wait();
                if (closed) throw new IllegalStateException("Aktivierung beendet.");
            }
            projections.acquire();
            try {
                writer.lockInterruptibly();
                try {
                    if (closed()) throw new IllegalStateException("Aktivierung beendet.");
                    long entered=time.getAsLong();
                    admission.record(entered-start);
                    try { return read.get(); }
                    finally { projection.record(time.getAsLong()-entered); }
                } finally { writer.unlock(); }
            } finally { projections.release(); }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Abgebrochen.",stopped);
        }
    }

    /**
     * Settle the reserved result when authority ends.
     * @param input accepted but unexecuted request
     */
    private static void reject(Input input) {
        input.ticket.result.completeExceptionally(new IllegalStateException("Aktivierung nicht verfügbar."));
    }

    /** Inspect admitted commands without parsing the diagnostics.
     * @return commands awaiting delivery */
    public synchronized int inputs() { return pending.size()+crossings.size(); }

    /**
     * Check both temporary and permanent loss of execution rights.
     * @return whether mutations must be refused
     */
    public synchronized boolean blocked() { return held || paused || closed; }

    /** Clear transient scheduling gates only under exclusive terminal ownership.
     * Normal execution is already disabled. Safety and permanent closure remain in force. */
    public synchronized void settlePause() {
        if (closed) return;
        if (held) hold(false);
        paused=false;
    }

    /** Revoke admission and release queued work. The current batch settles as its writer exits. */
    public synchronized void close() {
        closed=true;
        while (!queue.isEmpty()) reject(queue.removeFirst());
        pending.clear();
        crossings.clear();
        notifyAll();
    }

    /**
     * Report temporary overload or administrative suspension.
     * @return whether new actions must be suspended
     */
    public synchronized boolean paused() { return held || paused; }

    /**
     * Check whether the writer has been revoked.
     * @return whether the activation is no longer available
     */
    public synchronized boolean closed() { return closed; }

    /**
     * Records completed live work without mixing start times from unrelated levels.
     * @param start actual monotonic dispatch time
     * @param elapsed total time through the end of the simulation
     * @param intervals process aggregate of within-level spacings
     */
    public void record(long start,long elapsed,Timings intervals) {
        if (previous!=0) {
            spacing.record(start-previous);
            intervals.record(start-previous);
        }
        previous=start;
        work.record(elapsed);
    }

    /**
     * Collect local pressure and timing measurements.
     * @return bounded diagnostics without credentials or input payloads
     */
    public synchronized String report() {
        return "Takt "+step+" Ausgesetzt "+deferred+" Annahmen "+sequence+" Eingang "+inputs()+" Spitze "+peak+
                " Rückstand "+behind+" Pausen "+pauses+" Angehalten "+paused+" Beendet "+closed+"\n"+
                "Laststufe "+budget.getGrade()+" CPU ns "+cpuNanos+" Messungen "+cpuSamples+
                " Eingangsalter ns "+age(time.getAsLong())+" Maximum bei Schritt ns "+longest+"\n"+
                spacing.report("Taktabstand")+work.report("Schrittdauer")+waits.report("Startverzug")+admission.report("Bildwartezeit")+projection.report("Bildaufbau");
    }
}
