package org.jadv.client;

import java.util.List;
import javafx.application.Platform;
import javafx.stage.Window;

/** Report a failed display check only after the JavaFX launcher has returned. */
public final class FxFailure {
    /** First error from the single driver thread in this test process. */
    private volatile Throwable cause;
    /** A clean toolkit exit alone does not complete the driver. */
    private volatile boolean complete;

    /** Signal that all scenario assertions have run. */
    public void passed() { complete=true; }

    /** One outcome per launched application. */
    public FxFailure() {}

    /**
     * Ask the FX thread to retire its windows before toolkit shutdown. Exiting the
     * VM from a worker can release the Metal queue during a pending display callback.
     * @param failure original test error
     */
    public void stop(Throwable failure) {
        cause=failure;
        try {
            Platform.runLater(()->{
                try {
                    for (var window:List.copyOf(Window.getWindows())) window.hide();
                } finally {
                    Platform.exit();
                }
            });
        } catch (IllegalStateException unavailable) {
            failure.addSuppressed(unavailable);
            Platform.exit();
        }
    }

    /** Called on the main thread after Application.launch, never on a JavaFX callback. */
    public void finish() {
        if (cause==null && complete) return;
        if (cause==null) cause=new AssertionError("JavaFX closed before scenario completion");
        cause.printStackTrace();
        System.err.println("JavaFX stopped after test failure");
        System.exit(1);
    }
}
