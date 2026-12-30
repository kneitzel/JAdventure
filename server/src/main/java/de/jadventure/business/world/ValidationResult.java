package de.jadventure.business.world;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of validating a fully initialized game object.
 *
 * <p>Use {@link #isValid()} to decide whether to admit the candidate and {@link #problems()} to report why it
 * failed. Each {@link Problem} carries a stable code, an optional attribute path and a human-readable diagnostic. An empty problem list represents success.</p>
 *
 * @param problems structured reasons why it cannot be used
 */
public record ValidationResult(List<Problem> problems) {
    /** Store a detached list so a later mutation cannot change this result. */
    public ValidationResult {
        problems = List.copyOf(problems);
    }

    /** @return whether the object passed every check */
    public boolean isValid() {
        return problems.isEmpty();
    }

    /**
     * A failed check on the whole object or one of its attributes.
     * @param code stable category of the failure
     * @param path attribute path or an empty string for a whole-object check
     * @param details human-readable diagnostic
     */
    public record Problem(String code, String path, String details) {
        /** Require all parts of the diagnostic. */
        public Problem {
            Objects.requireNonNull(code, "diagnostic code");
            Objects.requireNonNull(path, "attribute path");
            Objects.requireNonNull(details, "diagnostic details");
        }
    }
}
