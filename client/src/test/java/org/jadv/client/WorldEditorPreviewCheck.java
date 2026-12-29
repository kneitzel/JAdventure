package org.jadv.client;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import org.jadv.client.render.model.AnimalRig;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

/** Native editor proof of an ordinary child game and its independent model preview. */
public final class WorldEditorPreviewCheck extends EditorNativeDriver {
    private static final String HUMAN="Levels/Humans/StartingVillage.json";
    private static final String MODEL="Models/EditorProbe/Hare.json";
    private static final String INVALID="Models/Scenery/Well.json";
    private final Path project;

    private WorldEditorPreviewCheck(Path evidence,Path project) {
        super(evidence,project);
        this.project=project;
    }

    /** @param args isolated output and approved original fixture */
    public static void main(String[] args) throws Exception {
        requirePrivateProfile();
        if (args.length!=2) throw new IllegalArgumentException("output and bundled world source");
        var output=Files.createDirectories(Path.of(args[0]));
        var project=output.resolve("world");
        copyWorld(Path.of(args[1]),project);
        Files.createDirectories(project.resolve(MODEL).getParent());
        model(project,project.resolve(MODEL),"Assets/Animals/hare.glb");
        new WorldEditorPreviewCheck(output,project).launch(240);
    }

    private static void model(Path project,Path file,String asset) throws Exception {
        var data=Game.JSON.createObjectNode().put("format",1).put("id",UUID.randomUUID().toString()).put("revision",1)
                .put("file",asset);
        var digest=java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(project.resolve(asset)));
        data.putObject("origin").put("creator","JAdventure").put("license","MIT")
                .put("source","Bundled JAdventure animal artwork").put("sha256",java.util.HexFormat.of().formatHex(digest));
        write(file,data);
    }

    @Override void scenario() throws Exception {
        playDraft();
        animation();
        System.out.println("WORLD_PREVIEW_NATIVE real-child draft-retained invalid-point all-seven-clips timing collision model-assignment invalid-model");
    }

    private void playDraft() throws Exception {
        var path=project.resolve(HUMAN);
        var original=Files.readAllBytes(path);
        open(HUMAN);
        var change=json(path);
        change.withObject("name").put("de","Erlenbrunn in der Spielprobe");
        replace("document",change.toPrettyString());
        click("level-map");
        click("level-fit");
        clickMap(new Point(120.5,62.5));
        click("level-play");
        click("preview-race");
        click("preview-vocation");
        click("preview-gear");
        replace("preview-rank","3");
        click("preview-start");
        awaitProcess("entered",()->rendered(app::previewStatus).text().contains("Spielprobe geöffnet"));
        require(Arrays.equals(original,Files.readAllBytes(path)),"isolated child saved the source draft");
        capture("preview-child-status");
        click("preview-stop");
        awaitProcess("stopped",()->!rendered(app::previewStatus).running());
        click("preview-close");
        click("save");
        await("preserved draft remains saveable",()->json(path).path("name").path("de").asText().contains("Spielprobe"));

        if (control("level-source")==null) click("level-map");
        click("level-fit");
        clickMap(new Point(17.5,59.5));
        click("level-play");
        click("preview-start");
        awaitProcess("invalid location",()->rendered(app::previewStatus).text().contains("blockiert")
                || rendered(app::previewStatus).text().contains("außerhalb"));
        click("preview-close");
    }

    private void animation() throws Exception {
        open(MODEL);
        click("model-preview");
        for (String state:AnimalRig.STATES) click("preview-state:"+state);
        click("preview-state:attack");
        click("preview-contact");
        settle();
        capture("preview-contact");
        click("preview-frame-next");
        click("preview-speed");
        click("preview-left");
        click("preview-closer");
        click("preview-collision");
        settle();
        capture("preview-phase-and-collision");
        require(Files.mismatch(evidence.resolve("preview-contact.png"),evidence.resolve("preview-phase-and-collision.png"))!=-1,
                "phase, camera and collision toggles did not change the rendered model");
        click("preview-next:attack");
        click("preview-model-apply");
        require(!json(project.resolve(MODEL)).has("animations"),"assignment saved before project confirmation");
        click("preview-close");
        click("save");
        await("animation mapping saved",()->json(project.resolve(MODEL)).path("animations").size()==AnimalRig.STATES.size());

        open(INVALID);
        click("model-preview");
        required("preview-model-reload");
        require(control("preview-state:attack")==null,"invalid model rendered as an assigned animation");
        capture("preview-invalid-model");
    }

    private void open(String path) throws Exception {
        replace("filter",path);
        click("node:"+json(project.resolve(path)).path("id").asText());
    }

    private void clickMap(Point point) throws Exception {
        var place=rendered(()->app.levelPoint(point));
        require(place!=null,"point outside visible viewport");
        click(place.x,place.y);
    }

    private void settle() throws Exception {
        for (int frame=0;frame<3;frame++) {
            Thread.sleep(25);
            rendered(()->null);
        }
    }

    private void awaitProcess(String action,java.util.concurrent.Callable<Boolean> ready) throws Exception {
        for (int step=0;step<380;step++) {
            if (ready.call()) return;
            Thread.sleep(250);
        }
        throw new AssertionError("Native preview "+action+" · "+rendered(app::previewStatus).text());
    }
}
