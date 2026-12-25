package org.jadv.client;

import com.fasterxml.jackson.annotation.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.neitzel.fx.docking.*;
import javafx.geometry.Rectangle2D;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** Local, versioned workspace geometry. Never serialises a control or a game object. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
enum ToolLayout {
    /** Main game workspace. */
    GAME("game"),
    /** Separate wizard window. */
    WIZARD("wizard");

    /** Stable filename component. */
    private final String key;
    /** Only the explicitly enumerated docking variants are allowed in layout files. */
    private static final ObjectMapper JSON = com.fasterxml.jackson.databind.json.JsonMapper.builder()
            .disable(com.fasterxml.jackson.databind.MapperFeature.INFER_PROPERTY_MUTATORS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .addMixIn(LayoutSnapshot.Branch.class, Branch.class)
            .addMixIn(DockTarget.class, Target.class)
            .addMixIn(TabPosition.class, Position.class)
            .addMixIn(DockableId.class, Id.class)
            .addMixIn(Rectangle2D.class, Bounds.class).build();

    /** @return local path independent of server addresses, accounts and character names */
    Path file() { return file(null); }

    /** @param hero character or null for a standalone profile
     * @return geometry file for this profile */
    Path file(java.util.UUID hero) { return Path.of(System.getProperty("user.home"),".jadventure","layout-"+key+(hero==null?"":"-"+hero)+".json"); }

    /**
     * @return validated structural envelope, or null on first use
     * @throws IOException for damaged or incompatible layouts
     */
    LayoutSnapshot read() throws IOException {
        return read(null);
    }

    /** @param hero local profile or null
     * @return validated layout or null
     * @throws IOException on invalid layout */
    LayoutSnapshot read(java.util.UUID hero) throws IOException {
        var path = file(hero);
        if (Files.notExists(path)) return null;
        if (Files.size(path)>131072) throw new IOException("Layout zu groß.");
        var state = JSON.readValue(path.toFile(),LayoutSnapshot.class);
        if (state==null || state.version()!=LayoutSnapshot.CURRENT_VERSION || state.windows().size()>6)
            throw new IOException("Unbekanntes Layout.");
        var primary=state.windows().stream().filter(LayoutSnapshot.Window::main).toList();
        if (primary.size()!=1) throw new IOException("Genau ein Hauptfenster erforderlich.");
        var main=primary.getFirst();
        var roots = main.roots().stream().map(LayoutSnapshot.Root::placement).toList();
        if (roots.size()!=4 || !roots.containsAll(List.of(LayoutSnapshot.Placement.CENTER,LayoutSnapshot.Placement.RIGHT,
                LayoutSnapshot.Placement.LEFT,LayoutSnapshot.Placement.BOTTOM))) throw new IOException("Layout unvollständig.");
        var centre = main.roots().stream().filter(root -> root.placement()==LayoutSnapshot.Placement.CENTER)
                .findFirst().orElseThrow().branch();
        if (!(centre instanceof LayoutSnapshot.Group group) || !group.id().value().equals("centre")
                || group.collapsed() || !group.tabs().equals(List.of(new DockableId("game"))))
            throw new IOException("Spielansicht fehlt.");
        return state;
    }

    /**
     * @param snapshot committed state before closing a manager
     * @throws IOException if the previous file could not be replaced
     */
    void save(LayoutSnapshot snapshot) throws IOException {
        save(snapshot,null);
    }

    /** @param snapshot committed state
     * @param hero local profile or null
     * @throws IOException on failed write */
    void save(LayoutSnapshot snapshot,java.util.UUID hero) throws IOException {
        Path path = file(hero);
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(),"layout-", ".tmp");
        try {
            JSON.writeValue(temporary.toFile(),snapshot);
            Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Split tree schema. */
    @JsonTypeInfo(use=JsonTypeInfo.Id.NAME,property="kind")
    @JsonSubTypes({@JsonSubTypes.Type(value=LayoutSnapshot.Group.class,name="group"),
            @JsonSubTypes.Type(value=LayoutSnapshot.Split.class,name="split")})
    private interface Branch {}

    /** Return locations of floating tools. */
    @JsonTypeInfo(use=JsonTypeInfo.Id.NAME,property="kind")
    @JsonSubTypes({@JsonSubTypes.Type(value=DockTarget.Area.class,name="area"),
            @JsonSubTypes.Type(value=DockTarget.Group.class,name="group"),
            @JsonSubTypes.Type(value=DockTarget.Split.class,name="split")})
    private interface Target {}

    /** Relative order within a tab group. */
    @JsonTypeInfo(use=JsonTypeInfo.Id.NAME,property="kind")
    @JsonSubTypes({@JsonSubTypes.Type(value=TabPosition.Append.class,name="append"),
            @JsonSubTypes.Type(value=TabPosition.After.class,name="after"),
            @JsonSubTypes.Type(value=TabPosition.Before.class,name="before")})
    private interface Position {}

    /** Use the same scalar representation for map keys and values. */
    private interface Id {
        /** @return tool identifier */
        @JsonValue String value();
    }

    /** JavaFX geometry expressed in logical pixels. */
    @JsonIgnoreProperties({"maxX","maxY"})
    private abstract static class Bounds {
        /**
         * @param x left coordinate
         * @param y top coordinate
         * @param width window width
         * @param height window height
         */
        @JsonCreator Bounds(@JsonProperty("minX") double x,@JsonProperty("minY") double y,
                            @JsonProperty("width") double width,@JsonProperty("height") double height) {}
    }
}
