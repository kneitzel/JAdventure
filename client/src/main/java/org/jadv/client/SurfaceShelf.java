package org.jadv.client;

import com.google.protobuf.Struct;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.Surface;
import org.jadv.protocol.Texture;
import static org.jadv.protocol.Wizard.*;

/** Authoring controls for immutable server versions. Publishing a type never paints a cell. */
final class SurfaceShelf extends ScrollPane {
    /** Wizard command owner. */
    private final WizardWindow window;
    /** Current socket. */
    private final AccountConnection connection;
    /** Editor selection including earlier versions. */
    final ComboBox<Surface> selection=new ComboBox<>();
    /** Loaded metadata by immutable symbol. */
    private final Map<Character,Surface> types=new LinkedHashMap<>();
    /** Loaded previews. */
    private final Map<Character,Image> images=new HashMap<>();
    /** One transfer per symbol at a time. */
    private final java.util.Set<Character> fetching=new java.util.HashSet<>();
    /** Earliest retry after failed transfer or decoding, in nanoseconds. */
    private final Map<Character,Long> retry=new HashMap<>();
    /** Authoring fields. */
    private final TextField id=field("id",""),name=field("name",""),description=field("description",""),
            colour=field("colour","#526e3b"),speed=field("speed","100"),height=field("height","0"),
            file=field("file",""),origin=field("origin","");
    /** Collision and transmission are independent. */
    private final CheckBox walk=new CheckBox("Begehbar"),light=new CheckBox("Sichtdurchlässig");
    /** Required uploader declaration. */
    private final CheckBox consent=new CheckBox("Eigenes Bild · Spiel, Übertragung und lokales Speichern erlaubt");
    /** Local preview before network transfer. */
    private final Canvas preview=new Canvas(112,112);
    /** Whether an obsolete callback must be ignored. */
    private volatile boolean closed;
    /** Prevent overlapping catalogue reads. */
    private boolean reading;

    /**
     * @param window wizard controls
     * @param connection current transport
     */
    SurfaceShelf(WizardWindow window,AccountConnection connection) {
        this.window=window;
        this.connection=connection;
        selection.setId("surfaceList");
        selection.setPromptText("Eigene Typversion");
        selection.setMaxWidth(230);
        selection.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(Surface type) {
                return type==null?"":type.name()+" · "+type.id()+" v"+type.version();
            }
            @Override public Surface fromString(String value) { throw new UnsupportedOperationException(); }
        });
        walk.setSelected(true);
        light.setSelected(true);
        file.textProperty().addListener((o,old,path)->{
            origin.clear();
            consent.setSelected(false);
            preview.getGraphicsContext2D().clearRect(0,0,preview.getWidth(),preview.getHeight());
        });
        consent.setId("surfaceConsent");
        consent.setWrapText(true);
        preview.setId("surfacePreview");
        var choose=new Button("Eigenes PNG auswählen …");
        choose.setOnAction(e->{
            var browser=new FileChooser();
            browser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG","*.png","*.PNG"));
            var chosen=browser.showOpenDialog(getScene().getWindow());
            if (chosen!=null) file.setText(chosen.getAbsolutePath());
        });
        var test=new Button("Vorschau");
        test.setId("surfaceTest");
        test.setOnAction(e->prepare(false));
        var submit=new Button("Typversion anlegen");
        submit.setId("surfaceSubmit");
        submit.setOnAction(e->prepare(true));
        var refresh=new Button("Palette aktualisieren");
        refresh.setOnAction(e->refresh());
        var box=new VBox(7,new Label("Typ-ID · für neue Version gleich lassen"),id,new Label("Name"),name,
                new Label("Beschreibung"),description,new Label("Grundfarbe · #RRGGBB"),colour,walk,light,
                new Label("Tempo · 10–200 %"),speed,new Label("Höhe · cm, nur Angabe"),height,
                choose,file,new Label("Herkunft und Urheber"),origin,consent,test,preview,submit,refresh);
        box.setPadding(new Insets(10));
        setFitToWidth(true);
        setPrefWidth(270);
        setContent(box);
    }

    /**
     * @param key stable field name
     * @param initial initial text
     * @return input field
     */
    private TextField field(String key,String initial) {
        var input=new TextField(initial);
        input.setId("surface-"+key);
        return input;
    }

    /** Fetch versions added by other wizards. */
    void refresh() {
        if (reading || closed) return;
        reading=true;
        window.send(data("action","palette","offset",types.size()),reply->{
            reading=false;
            for (var row:rows(reply,"rows")) {
                var value=Surface.read(row,index(row,"symbol"),index(row,"version"));
                types.put(value.symbol(),value);
                selection.getItems().add(value);
            }
            if (types.size()<index(reply,"total")) refresh();
            window.draw();
        });
    }

    /** @param count current number of registered types */
    void observe(int count) { if (types.size()<count) refresh(); }

    /**
     * @param code terrain symbol
     * @return fallback colour or null for built-in terrain
     */
    Color colour(char code) {
        var type=types.get(code);
        return type==null?null:Color.web(type.colour());
    }

    /**
     * @param code symbol actually in the viewport
     * @return loaded image or null while awaiting the transfer
     */
    Image image(char code) {
        var value=types.get(code);
        if (value==null || value.texture().isEmpty()) return null;
        if (!closed && !images.containsKey(code) && (!retry.containsKey(code)
                || System.nanoTime()-retry.get(code)>=0) && fetching.add(code)) {
            window.background(()->{
                try {
                    byte[] bytes=Materials.image(connection,value);
                    Platform.runLater(()->{
                        if (closed) return;
                        var picture=new Image(new ByteArrayInputStream(bytes));
                        if (picture.isError()) { failed(code); return; }
                        fetching.remove(code);
                        retry.remove(code);
                        images.put(code,picture);
                        window.draw();
                    });
                } catch (IOException | RuntimeException error) {
                    Platform.runLater(()->{ if (!closed) failed(code); });
                }
            });
        }
        return images.get(code);
    }

    /** @param publish true only for the explicit creation button */
    private void prepare(boolean publish) {
        try {
            var value=new Surface((char)Surface.FIRST,id.getText().strip(),1,name.getText().strip(),
                    description.getText().strip(),colour.getText().strip(),"",walk.isSelected(),
                    Integer.parseInt(speed.getText()),light.isSelected()?100:0,Integer.parseInt(height.getText()));
            String path=file.getText().strip(),source=origin.getText().strip();
            if (publish && !path.isEmpty() && (!consent.isSelected() || source.length()<5 || source.length()>240))
                throw new IllegalArgumentException("Herkunft und eigene Nutzungsrechte bestätigen.");
            setDisable(true);
            window.background(()->process(value,path,source,publish));
        } catch (NumberFormatException failure) { window.message("Tempo und Höhe als ganze Zahlen eingeben."); }
        catch (IllegalArgumentException failure) { window.message(failure.getMessage()); }
    }

    /**
     * @param value validated metadata
     * @param path local path only
     * @param source declaration
     * @param publish whether to send the bytes
     */
    private void process(Surface value,String path,String source,boolean publish) {
        try {
            byte[] bytes;
            if (path.isEmpty()) bytes=new byte[0];
            else {
                try (var in=Files.newInputStream(Path.of(path))) { bytes=in.readNBytes(Texture.LIMIT+1); }
                Texture.check(bytes);
            }
            String digest=bytes.length==0?"":Texture.digest(bytes);
            if (publish) {
                for (int i=0;i<bytes.length && !closed;i+=2048) {
                    String part=Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes,i,Math.min(i+2048,bytes.length)));
                    var request=i+2048<bytes.length?data("action","upload","offset",i,"bytes",part)
                            :data("action","upload","offset",i,"bytes",part,"digest",digest,"origin",source,
                            "rights","own-game-transfer-cache");
                    request(request);
                }
            }
            if (closed) return;
            var result=publish?request(data("action","define","id",value.id(),"name",value.name(),
                    "description",value.description(),"texture",digest,"walkable",value.walkable(),"light",value.light(),
                    "height",value.height(),"speed",value.speed(),"colour",value.colour())):null;
            Platform.runLater(()->{
                if (closed) return;
                setDisable(false);
                var g=preview.getGraphicsContext2D();
                g.setFill(Color.web(value.colour()));
                g.fillRect(0,0,112,112);
                if (bytes.length>0) g.drawImage(new Image(new ByteArrayInputStream(bytes)),0,0,112,112);
                if (result==null) window.message("Lokale Vorschau");
                else {
                    refresh();
                    consent.setSelected(false);
                    window.message("Angelegt · "+value.id()+" v"+index(result,"version"));
                }
            });
        } catch (IOException | RuntimeException error) {
            Platform.runLater(()->{
                if (!closed) {
                    setDisable(false);
                    window.message(error instanceof IllegalArgumentException?error.getMessage():"Datei oder Verbindung prüfen.");
                }
            });
        }
    }

    /**
     * @param command one authorised fragment or final definition
     * @return server acknowledgement
     * @throws IOException on transport loss
     */
    private Struct request(Struct command) throws IOException {
        var result=connection.wizard(command);
        if (result.special()==null) throw new IllegalArgumentException(result.message());
        return result.special();
    }

    /** Forget file paths, previews and privileged definitions. */
    void clear() {
        closed=true;
        types.clear();
        images.clear();
        selection.getItems().clear();
        for (var input:List.of(file,origin,id,name,description,colour,speed,height)) input.clear();
        preview.getGraphicsContext2D().clearRect(0,0,112,112);
    }

    /** A rejected page leaves the previous complete pages available for retry. */
    void rejected() { reading=false; }

    /** @param code failed transfer, eligible again on a later draw */
    private void failed(char code) {
        fetching.remove(code);
        retry.put(code,System.nanoTime()+2_000_000_000L);
        window.message("Bild nicht verfügbar.");
    }
}
