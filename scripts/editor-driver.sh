# Prepare the driver only inside the disposable app copy supplied by a check.
prepare_editor_driver() {
    local input="$1" cfg
    mkdir -p "$input/test/org/jadv/editor"
    cp editor/target/test-classes/org/jadv/editor/EditorCheck*.class "$input/test/org/jadv/editor/"
    cfg="$input/JAdventureEditor.cfg"
    grep -Fxq 'app.mainclass=org.jadv.editor.EditorLauncher' "$cfg"
    sed -i '' 's/^app.mainclass=org.jadv.editor.EditorLauncher$/app.mainclass=org.jadv.editor.EditorCheck\napp.classpath=$APPDIR\/test/' "$cfg"
}
