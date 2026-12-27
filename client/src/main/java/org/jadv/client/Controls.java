package org.jadv.client;

import javafx.geometry.Insets;
import javafx.geometry.Point3D;
import javafx.geometry.Pos;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Scale;
import org.jadv.client.model.Figures;
import org.jadv.protocol.*;
import java.util.*;
import java.util.function.Consumer;

/** Small, painted interface elements shared by the entrance and character sheet. */
final class Controls {
    /** Strokes on a 24 unit design grid. */
    private static final Map<String,String> DRAWINGS=Map.ofEntries(
        Map.entry("chest","M3 5 L8 2 Q12 9 16 2 L21 5 L19 11 L17 10 L18 21 L6 21 L7 10 L5 11 Z M7 16 L17 16"),
        Map.entry("legs","M5 3 H19 L20 21 H14 L12 10 L10 21 H4 Z M5 7 H19"),
        Map.entry("sword","M3 21 L8 16 M4 12 L12 20 M7 13 L17 3 L21 3 L21 7 L11 17 Z"),
        Map.entry("greatsword","M2 22 L9 15 M4 11 L13 20 M6 13 L16 3 L22 2 L21 8 L11 18 Z M9 15 L19 5"),
        Map.entry("shield","M3 5 L12 2 L21 5 L20 14 Q18 19 12 22 Q6 19 4 14 Z M12 6 V17 M8 10 H16"),
        Map.entry("walk","M14 4 A2 2 0 1 1 10 4 A2 2 0 1 1 14 4 M5 13 L7 9 L12 8 L16 12 L20 12 M12 8 L10 14 L15 17 L16 22 M10 14 L8 19 L4 22"),
        Map.entry("run","M18 4 A2 2 0 1 1 14 4 A2 2 0 1 1 18 4 M3 10 L8 7 L14 9 L17 13 L22 10 M14 9 L10 15 L16 17 L15 22 M10 15 L6 18 L2 16"),
        Map.entry("bag","M8 5 Q8 0 16 5 M4 11 Q4 5 10 5 H14 Q20 5 20 11 V21 H4 Z M8 21 V14 H16 V21 M10 10 H14"),
        Map.entry("map","M2 19 L8 5 L12 13 L15 8 L22 19 Z M6 10 L8 12 L10 10 M16 4 L19 4"),
        Map.entry("exit","M10 3 H4 V21 H10 M9 12 H21 M16 7 L21 12 L16 17")
    );

    /** Utility class. */
    private Controls() {}

    /** Creates a text label with a stable style class.
     * @param text visible text
     * @param style visual role
     * @return label
     */
    static Label text(String text,String style) {
        var label=new Label(text);
        label.getStyleClass().add(style);
        return label;
    }

    /** Creates an original line icon.
     * @param id drawing key
     * @return glyph centered on a fixed tile
     */
    static StackPane icon(String id) {
        var shape=new SVGPath();
        shape.setContent(DRAWINGS.get(id));
        shape.getStyleClass().add("glyph");
        var tile=new StackPane(shape);
        tile.setMinSize(23,23);
        tile.setPrefSize(23,23);
        return tile;
    }

    /** Allocates the available gap.
     * @return a flexible spacer
     */
    static Region space() {
        var node=new Region();
        HBox.setHgrow(node,Priority.ALWAYS);
        VBox.setVgrow(node,Priority.ALWAYS);
        return node;
    }

    /** Creates a styled button with a stable ID.
     * @param id control key
     * @param text caption
     * @param action click handler
     * @return new action
     */
    static Button button(String id,String text,Runnable action) {
        var button=new Button(text);
        button.setId(id);
        button.setOnAction(e->action.run());
        button.setFocusTraversable(false);
        return button;
    }

    /** Renders the currently worn items at a readable scale independent of the map.
     * @param name test profile
     * @param worn equipped IDs
     * @param size square viewport in pixels
     * @return a miniature on a transparent background
     */
    static SubScene portrait(String name,Set<String> worn,double size) {
        var figure=Figures.human(name,worn);
        figure.pose("idle",.2);
        var sun=new DirectionalLight(Color.web("#b6ab9a"));
        sun.setDirection(new Point3D(.4,1,1));
        var art=new Group(figure.node());
        double s=size/207;
        art.getTransforms().addAll(new Scale(s,s,s),new Rotate(8,Rotate.X_AXIS),new Rotate(-24,Rotate.Y_AXIS));
        art.setTranslateX(size/2);
        art.setTranslateY(size*.91);
        var scene=new SubScene(new Group(art,sun,new AmbientLight(Color.web("#909ab0"))),
                size,size,true,SceneAntialiasing.BALANCED);
        scene.setMouseTransparent(true);
        return scene;
    }

    /** Persistent play controls, independent of the inventory. */
    static final class Bar extends HBox {
        /** Actions in keyboard order. */
        final List<Button> actions=new ArrayList<>();

        /** Binds a shortcut strip.
         * @param send network connection
         */
        Bar(Consumer<Command> send) {
            super(6);
            getStyleClass().add("bar");
            setMaxSize(USE_PREF_SIZE,USE_PREF_SIZE);
            String[] ids={"walk","run","attack","block"};
            String[] names={"Gehen","Laufen","Angriff","Blocken"};
            for (int i=0;i<ids.length;i++) {
                String op=ids[i];
                var b=button(op,names[i],()->send.accept(Link.action(op,null)));
                b.setGraphic(icon(i==2?"sword":i==3?"shield":op));
                b.setTooltip(new Tooltip(names[i]+"  ·  "+(i+1)));
                b.setGraphicTextGap(8);
                getChildren().add(b);
                actions.add(b);
            }
        }

        /** Highlights the selected pace and temporary gesture.
         * @param gait currently selected pace
         * @param action current clip
         */
        void select(String gait,String action) {
            for (var b:actions) b.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("active"),
                    b.getId().equals(gait) || ((action.equals("attack") || action.equals("block")) && b.getId().equals(action)));
        }
    }

    /** Converts public equipment IDs to the renderer's model keys.
     * @param frame current catalog references
     * @param actor equipped actor
     * @return equipped model keys
     */
    static Set<String> models(Frame frame, Actor actor) {
        return actor.equipped().stream().map(frame.types()::get).map(Game.ITEM_TYPES::get)
                .filter(Objects::nonNull).map(ItemType::modelId).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** The inventory and occupied slots are replaced together on every ownership change. */
    static final class Sheet {
        /** Rule data sent during admission. */
        private final Welcome welcome;
        /** Submits equipment changes. */
        private final Consumer<Command> send;
        /** Avoids rebuilding the model for positional updates. */
        private Set<String> worn;
        /** Server attributes, absent in local mode. */
        Race race;
        /** Last inventory view. */
        private Set<String> carried;
        /** Private counts, independent of historical receipts. */
        private Map<String,Integer> amounts=Map.of();
        /** Latest types used to render the private list and equipment slots. */
        private Map<String,String> types=Map.of();
        /** Number of connected players. */
        private final Label online=text("","online");
        /** Contents survive closing and reopening a tab. */
        final VBox character = panel("character");
        /** Live slot controls. */
        final VBox equipment = panel("equipment");
        /** Private items only. */
        final VBox inventory = panel("inventory");
        /** Public actors and ground objects. */
        final ListView<String> surroundings = new ListView<>();
        /** This session's latest feedback, newest first. */
        final ListView<String> events = new ListView<>();
        /** Current local position. */
        private final Label position = text("","muted");
        /** Last projected list, to avoid layout churn on each movement. */
        private List<Nearby> nearby = List.of();

        /** A row keeps the exact observation even when labels coincide.
         * @param label visible text
         * @param key observation key, empty for an item */
        private record Nearby(String label,String key) {}

        /** Resolve the selected row again against personal observations.
         * @param field current play surface
         * @param talk request a conversation with a selected smith */
        void choose(Field field,boolean talk) {
            int index=surroundings.getSelectionModel().getSelectedIndex();
            if (index<0 || index>=nearby.size()) return;
            field.selectMember(nearby.get(index).key());
            if (talk && Game.SMITH.equals(field.targets.selected())) field.speak.run();
        }

        /**
         * @param welcome received profile
         * @param send action handler
         */
        Sheet(Welcome welcome,Consumer<Command> send) {
            this.welcome=welcome;
            this.send=send;
            surroundings.setPlaceholder(text("Niemand und nichts in Sicht.","muted"));
            events.setPlaceholder(text("Noch keine Meldungen.","muted"));
            surroundings.setId("surroundings");
            position.setId("accountPosition");
            events.setId("events");
        }

        /**
         * @param id stable control name
         * @return padded tool content
         */
        private static VBox panel(String id) {
            var box = new VBox(7);
            box.setId(id);
            box.setMinWidth(255);
            box.setPadding(new Insets(12));
            box.getStyleClass().add("sheet");
            return box;
        }

        /** @param message feedback belonging to this game */
        void notice(String message) {
            var rows = events.getItems();
            rows.addFirst(message);
            if (rows.size()>100) rows.removeLast();
            events.scrollTo(0);
        }

        /**
         * @param frame current visible world
         * @param self local character
         */
        private void observe(Frame frame,Actor self) {
            position.setText(String.format(Locale.ROOT,"Position  %.1f / %.1f",self.x(),self.y()).replace('.',','));
            var visible = new ArrayList<Nearby>();
            var repeated=Targets.duplicates(frame.actors());
            frame.actors().stream().filter(actor -> !actor.key().equals(self.key()))
                    .sorted(Comparator.comparing(Actor::name))
                    .map(actor->new Nearby(Targets.label(actor,repeated),actor.key())).forEach(visible::add);
            frame.ground().keySet().stream().map(frame.types()::get)
                    .map(type -> switch (type) {
                        case "outline" -> "Gegenstand";
                        case "light" -> "Licht";
                        default -> welcome.itemTypes().get(type).name();
                    }).sorted().map(label->new Nearby(label,"")).forEach(visible::add);
            if (!visible.equals(nearby)) {
                nearby = visible;
                surroundings.getSelectionModel().clearSelection();
                surroundings.getItems().setAll(visible.stream().map(Nearby::label).toList());
            }
        }

        /** Discard data and selection before another scope can take effect. */
        void conceal() {
            nearby=List.of();
            surroundings.getItems().clear();
            position.setText("");
        }

        /** Refreshes the slots without exposing other players' inventories.
         * @param frame private snapshot
         * @param self local character
         */
        void show(Frame frame,Actor self) {
            observe(frame,self);
            long n=frame.actors().stream().filter(a->!a.name().equals(self.name())).count();
        online.setText(race==null ? "●  "+(frame.actors().size()-1)+" von 2 online" : "●  "+n+" weitere Figuren sichtbar");
            if (self.equipped().equals(worn) && frame.inventory().equals(carried)
                    && amounts.equals(frame.amounts()) && types.entrySet().stream()
                    .allMatch(entry->entry.getValue().equals(frame.types().get(entry.getKey())))) return;
            amounts=frame.amounts();
            types=new HashMap<>();
            worn=self.equipped();
            carried=frame.inventory();
            var copies = new HashMap<String,List<String>>();
            java.util.stream.Stream.concat(carried.stream(),worn.stream()).sorted()
                    .forEach(id -> {
                        types.put(id,frame.types().get(id));
                        copies.computeIfAbsent(frame.types().get(id), k -> new ArrayList<>()).add(id);
                    });
            var badge=new StackPane(portrait(self.name(),models(frame,self),92));
            badge.getStyleClass().add("medallion");
            var row=new HBox(12,badge,new VBox(4,text(self.name(),"name"),online));
            row.setAlignment(Pos.CENTER_LEFT);
            var attributes=text(race==null ? "Noch keine Attribute." :
                    race.label()+" · "+race.heightCm()+" cm · Radius "+race.radiusCm()+" cm\nSehstärke "+
                    race.vision()+" · Sichtbarkeit "+race.visibility()+" %","muted");
            attributes.setId("accountAttributes");
            attributes.setWrapText(true);
            character.getChildren().setAll(row,position,attributes);
            equipment.getChildren().clear();
            var extra=new TreeSet<>(worn);
            // A dagger can occupy either hand. Do not invent a side from its catalog default.
            boolean flexible=worn.stream().anyMatch(id->"dagger".equals(types.get(id)));
            String[] keys={"chest","legs","main","off"};
            String[] labels={"Brust","Beine","Haupthand","Nebenhand"};
            for (int i=0;i<keys.length;i++) {
                String key=keys[i];
                String id=worn.stream().filter(piece->!"dagger".equals(types.get(piece)))
                        .filter(piece -> welcome.itemTypes().get(frame.types().get(piece))
                        .slots().contains(key)).findFirst().orElse(null);
                if (id==null && flexible && (key.equals("main") || key.equals("off"))) continue;
                if (id!=null) extra.remove(id);
                ItemType item=id==null ? null : welcome.itemTypes().get(frame.types().get(id));
                equipment.getChildren().add(line("slot-"+key,id,item,item==null ? List.of() : copies.get(item.id()),labels[i],key.equals("main")?"sword":key.equals("off")?"shield":key));
            }
            for (var id:extra) {
                var item=welcome.itemTypes().get(types.get(id));
                String slot="dagger".equals(item.id())?"Hand":"Angelegt";
                equipment.getChildren().add(line("worn-"+id,id,item,copies.get(item.id()),slot,item.modelId()));
            }
            inventory.getChildren().setAll(title("Gegenstände",Integer.toString(carried.size())));
            if (carried.isEmpty()) {
                var help=text("Klicke auf ein Fundstück, um es einzusammeln.","muted");
                help.setWrapText(true);
                help.setMaxWidth(235);
                inventory.getChildren().add(help);
            }
            var list = new VBox(4);
            for (String id : carried.stream().sorted(Comparator.<String,String>comparing(frame.types()::get)
                    .thenComparing(Comparator.naturalOrder())).toList()) {
                var item = welcome.itemTypes().get(frame.types().get(id));
                list.getChildren().add(line("equip-"+id,id,item,copies.get(item.id()),null,item.modelId()));
            }
            if (!carried.isEmpty()) {
                var scroll = new ScrollPane(list);
                scroll.setFitToWidth(true);
                scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
                scroll.getStyleClass().add("inventory");
                scroll.setMinHeight(44);
                VBox.setVgrow(scroll,Priority.ALWAYS);
                inventory.getChildren().add(scroll);
            }
        }

        /** Builds a section heading.
         * @param title name
         * @param count optional number
         * @return section heading
         */
        private HBox title(String title,String count) {
            var row=new HBox(text(title,"section"),space(),text(count,"gold"));
            row.setAlignment(Pos.CENTER_LEFT);
            row.setPadding(new Insets(9,0,3,0));
            return row;
        }

        /** Renders an equipment slot or an inventory item with an explicit verb.
         * @param key stable control ID
         * @param id instance ID or null for a vacant slot
         * @param item currently assigned type
         * @param copies sorted owned copies of this type
         * @param slot optional slot name
         * @param fallback outline for an empty slot
         * @return row node
         */
        private HBox line(String key,String id,ItemType item,List<String> copies,String slot,String fallback) {
            var row=new HBox(8);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("piece");
            if (item==null) {
                row.getStyleClass().add("vacant");
                row.getChildren().addAll(icon(fallback),text(slot,"muted"),space(),text("–","muted"));
            } else {
                var control=button(key,slot==null?"Anlegen":"Ablegen",
                        ()->send.accept(Link.action(slot==null?"equip":"unequip",id)));
                control.getStyleClass().add("change");
                control.setVisible(Game.ITEM_TYPES.containsKey(item.id()));
                control.setManaged(control.isVisible());
                String suffix = copies.size()>1 ? " · "+(copies.indexOf(id)+1) : "";
                if (amounts.containsKey(id)) suffix+=" × "+amounts.get(id);
                var label=text(item.name()+suffix,"item");
                label.setTooltip(new Tooltip(item.name()+" · "+id));
                Node description=slot==null?label:new VBox(text(slot,"slot"),label);
                row.getChildren().addAll(icon(item.modelId()),description,space(),control);
            }
            return row;
        }
    }
}
