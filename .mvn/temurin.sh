# JAdventure macOS arm64 toolchain. Source from the checkout, never from a save.
jadv_select_temurin() {
    if [ "$(uname -s)" != Darwin ] || [ "$(uname -m)" != arm64 ]; then
        echo 'JAdventure requires macOS arm64 for this desktop build.' >&2
        return 1
    fi
    for jadv_home in "${JADV_JAVA_HOME:-}" "$HOME/.local/share/jadventure/temurin-25.0.5.1+2/Contents/Home" \
        "${JAVA_HOME:-}" /Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home; do
        [ -n "$jadv_home" ] || continue
        if [ -x "$jadv_home/bin/java" ] && [ -x "$jadv_home/bin/jpackage" ] &&
            grep -Fxq 'IMPLEMENTOR_VERSION="Temurin-25.0.5.1+2"' "$jadv_home/release" &&
            grep -Fxq 'OS_ARCH="aarch64"' "$jadv_home/release" &&
            grep -Fxq 'OS_NAME="Darwin"' "$jadv_home/release"; then
            export JAVA_HOME="$jadv_home"
            export PATH="$JAVA_HOME/bin:$PATH"
            return 0
        fi
        [ -z "${JADV_JAVA_HOME:-}" ] || break
    done
    echo 'Eclipse Temurin 25.0.5.1+2 (macOS arm64) required. See docs/OPERATIONS.md or docs/OPERATIONS_de.md.' >&2
    return 1
}
jadv_select_temurin
