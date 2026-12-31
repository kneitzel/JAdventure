package de.jadventure.application.world.authoring;

import de.jadventure.application.world.authoring.MapDraft.Brush;
import de.jadventure.application.world.authoring.MapDraft.Layer;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Decoration;
import de.jadventure.facade.game.client.protocol.SceneArtwork;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Open a graphical local workbench for validated V2 maps.
 *
 * <p>The canvas reports exact cell coordinates. Grid tools submit authored
 * attributes through {@link MapDraft}. Catalogue tools, undo and redo use
 * the same {@link WorldDraft}, so every successful operation can be reversed
 * in order. {@link DefinitionWorkbench} inspects that history without creating
 * a second draft. Workbench exports recheck opened and imported inputs with
 * {@link DefinitionDraft#requireOriginal} before publishing a new directory. A preview rereads the last
 * opened or exported folder in its own local server process using
 * {@link WorldPreview}.</p>
 */
final class GraphicalWorldEditor {
    /** First port offered for a separate offline account server. */
    private static final int PREVIEW_PORT = 8793;
    /** Native desktop window of one local editing session. */
    private final JFrame window = new JFrame("JAdventure V2 · World editor");
    /** Source and draft context visible next to file operations. */
    private final JLabel sourceLabel = new JLabel();
    /** Visible result or validation diagnostic for the last operation. */
    private final JLabel status = new JLabel();
    /** Current canvas selection in qualified map coordinates. */
    private final JLabel coordinates = new JLabel("Select a cell on the map");
    /** Exact map choices in the checked draft. */
    private final JComboBox<String> maps = new JComboBox<>();
    /** Which workbench gesture to apply at a cell. */
    private final JComboBox<Tool> tools = new JComboBox<>(Tool.values());
    /** Reusable stock appearance choices shared with the regular game. */
    private final JComboBox<String> palette = new JComboBox<>(SceneArtwork.keys().toArray(String[]::new));
    /** Orientation of the next new placement. */
    private final JComboBox<Integer> turns = new JComboBox<>(new Integer[]{0, 1, 2, 3});
    /** Optional binding of new doors to an existing gate at the same cell. */
    private final JTextField gate = new JTextField();
    /** Walkability or visibility symbol of the current terrain brush. */
    private final JComboBox<Brush> brushes = new JComboBox<>(Brush.values());
    /** Existing candidate placements in the selected cell. */
    private final JComboBox<Placement> placements = new JComboBox<>();
    /** Targetable preview entries belonging to the selected map. */
    private final JComboBox<String> entries = new JComboBox<>();
    /** Editable port for the isolated preview, always started on loopback. */
    private final JSpinner port = new JSpinner(new SpinnerNumberModel(PREVIEW_PORT, 1024, 65535, 1));
    /** Starts or stops the currently owned preview. */
    private final JButton preview = new JButton("Start saved preview");
    /** Layer checkboxes retain independent visibility settings. */
    private final EnumMap<Layer, JCheckBox> shown = new EnumMap<>(Layer.class);
    /** Layer checkboxes retain independent editor locks. */
    private final EnumMap<Layer, JCheckBox> locked = new EnumMap<>(Layer.class);
    /** Scrollable coordinate projection of the validated map. */
    private final WorldMapCanvas canvas = new WorldMapCanvas(this::gesture);
    /** All opened input paths protected from export for the lifetime of this project. */
    private final Set<Path> protectedInputs = new LinkedHashSet<>();
    /** Checked state of the main source when this project opened. */
    private WorldCatalog originalSource;
    /** The checked project and its session history. */
    private WorldDraft draft;
    /** Last opened source directory. */
    private Path sourceRoot;
    /** Most recently opened or exported directory used for saved previews. */
    private Path savedPath;
    /** Last opened or successfully exported catalog used to recognize pending changes. */
    private WorldCatalog saved;
    /** Map currently loaded in the canvas. */
    private Map map;
    /** Exact editable map adapter, recreated when changing maps. */
    private MapDraft mapDraft;
    /** Current cell used to show placement slots and exact coordinates. */
    private Cell cell;
    /** Owners of preview processes are tracked until cleanup completes. */
    private Thread previewWorker;
    /** Avoid reacting to combo box events while replacing their model. */
    private boolean refreshing;

    /**
     * Construct one workbench around an already checked source.
     * @param source validated catalog from a selected local root
     * @param root canonical directory protected against export
     */
    private GraphicalWorldEditor(WorldCatalog source, Path root) {
        window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            /** {@inheritDoc} */
            @Override
            public void windowClosing(WindowEvent event) {
                if (mayDiscard()) {
                    stopPreview();
                    window.dispose();
                }
            }
        });
        var content = new JPanel(new BorderLayout(12, 12));
        content.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        window.setContentPane(content);
        content.add(header(), BorderLayout.NORTH);
        var scroll = new JScrollPane(canvas);
        scroll.getHorizontalScrollBar().setUnitIncrement(WorldMapCanvas.CELL_SIZE);
        scroll.getVerticalScrollBar().setUnitIncrement(WorldMapCanvas.CELL_SIZE);
        content.add(scroll, BorderLayout.CENTER);
        content.add(new JScrollPane(inspector()), BorderLayout.EAST);
        content.add(status, BorderLayout.SOUTH);
        maps.addActionListener(event -> {
            if (!refreshing) {
                perform(() -> loadMap(true));
            }
        });
        tools.addActionListener(event -> canvas.stroke(tools.getSelectedItem() == Tool.PAINT));
        openProject(source, root);
        window.setMinimumSize(new Dimension(820, 560));
        window.setSize(1120, 780);
        window.setLocationByPlatform(true);
    }

    /**
     * Open the workbench on the graphical event thread.
     * @param source checked world
     * @param root canonical protected source root
     * @throws IllegalArgumentException if the JDK has no graphical session
     */
    static void open(WorldCatalog source, Path root) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalArgumentException("The graphical editor needs a desktop session. Use world-folder edit for terminal work.");
        }
        SwingUtilities.invokeLater(() -> new GraphicalWorldEditor(source, root).window.setVisible(true));
    }

    /**
     * Build the controls that act on the complete checked draft.
     * @return header with source context and history actions
     */
    private JPanel header() {
        var header = new JPanel(new BorderLayout(10, 4));
        var title = new JLabel("Offline world editor");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 21f));
        header.add(title, BorderLayout.WEST);
        header.add(sourceLabel, BorderLayout.CENTER);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.add(button("Open world…", this::openSelectedWorld));
        actions.add(button("Undo", () -> history(false)));
        actions.add(button("Redo", () -> history(true)));
        actions.add(button("Export copy…", this::export));
        header.add(actions, BorderLayout.EAST);
        return header;
    }

    /**
     * Arrange the editing tools around the current map and cell selection.
     * @return inspector with grid, catalogue and preview controls
     */
    private JPanel inspector() {
        var inspector = new JPanel();
        inspector.setLayout(new BoxLayout(inspector, BoxLayout.Y_AXIS));
        inspector.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        inspector.setPreferredSize(new Dimension(300, 710));
        inspector.add(group("Map", labeled("Definition", maps), coordinates));
        inspector.add(layerControls());
        inspector.add(group("Grid tools", labeled("Action", tools), labeled("Terrain brush", brushes),
                labeled("New stock piece", palette), labeled("Quarter turns", turns), labeled("Optional door gate", gate),
                new JLabel("Paint: drag an inclusive rectangle")));
        var adjust = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        adjust.add(button("Rotate selected", () -> editPlacement(false)));
        adjust.add(button("Remove", () -> editPlacement(true)));
        inspector.add(group("Placements in this cell", placements, adjust));
        inspector.add(group("Project catalogue",
                button("Definitions and balancing…", this::editDefinitions),
                button("Apply definition edits…", this::applyCatalogue),
                button("Import checked world…", this::importWorld)));
        preview.addActionListener(event -> perform(this::togglePreview));
        inspector.add(group("Isolated account preview", labeled("Entry", entries), labeled("Loopback port", port), preview));
        inspector.add(Box.createVerticalGlue());
        return inspector;
    }

    /**
     * Create separate visibility and editing controls for each available layer.
     * @return the layer control panel
     */
    private JPanel layerControls() {
        var panel = new JPanel(new GridLayout(0, 3, 5, 4));
        panel.setBorder(BorderFactory.createTitledBorder("Layers"));
        panel.add(new JLabel("Layer"));
        panel.add(new JLabel("Show"));
        panel.add(new JLabel("Lock"));
        for (var layer : Layer.values()) {
            var show = new JCheckBox();
            show.setSelected(true);
            show.getAccessibleContext().setAccessibleName("Show " + layer.title);
            shown.put(layer, show);
            show.addActionListener(event -> {
                canvas.visible(layer, show.isSelected());
                refreshPlacements();
            });
            var lock = new JCheckBox();
            lock.getAccessibleContext().setAccessibleName("Lock " + layer.title);
            locked.put(layer, lock);
            lock.addActionListener(event -> {
                if (mapDraft != null) {
                    mapDraft.lock(layer, lock.isSelected());
                }
            });
            panel.add(new JLabel(layer.title));
            panel.add(show);
            panel.add(lock);
        }
        return panel;
    }

    /**
     * Compose a compact inspector section.
     * @param title section label
     * @param components controls in task order
     * @return bordered panel
     */
    private static JPanel group(String title, java.awt.Component... components) {
        var panel = new JPanel(new GridLayout(0, 1, 5, 5));
        panel.setBorder(BorderFactory.createTitledBorder(title));
        for (var component : components) {
            panel.add(component);
        }
        return panel;
    }

    /**
     * Bind a visible label to its native input.
     * @param title input label
     * @param input interactive component
     * @return form row with both parts
     */
    private static JPanel labeled(String title, java.awt.Component input) {
        var row = new JPanel(new BorderLayout(5, 0));
        var label = new JLabel(title);
        label.setLabelFor(input);
        row.add(label, BorderLayout.WEST);
        row.add(input, BorderLayout.CENTER);
        return row;
    }

    /**
     * Route a desktop action through the common diagnostic boundary.
     * @param title author-facing operation
     * @param action checked local operation
     * @return button executing the given operation
     */
    private JButton button(String title, Edit action) {
        var button = new JButton(title);
        button.addActionListener(event -> perform(action));
        return button;
    }

    /**
     * Apply the current tool to an exact canvas gesture.
     * @param first origin cell
     * @param last destination cell
     */
    private void gesture(Cell first, Cell last) {
        perform(() -> {
            if (mapDraft == null) {
                return;
            }
            switch ((Tool) tools.getSelectedItem()) {
                case SELECT -> select(last);
                case PLACE -> {
                    mapDraft.place(last, (String) palette.getSelectedItem(), (Integer) turns.getSelectedItem(), gate.getText().strip());
                    editApplied(last, "Placed " + palette.getSelectedItem());
                }
                case PAINT -> {
                    mapDraft.paint(first, last, (Brush) brushes.getSelectedItem());
                    editApplied(last, "Checked terrain stroke");
                }
                case MOVE -> {
                    mapDraft.move(selectedPlacement().index(), last);
                    tools.setSelectedItem(Tool.SELECT);
                    editApplied(last, "Moved selected placement");
                }
            }
        });
    }

    /**
     * Select a cell without editing its contents.
     * @param selected exact map coordinates
     */
    private void select(Cell selected) {
        cell = selected;
        canvas.display(map, cell);
        updateCoordinates();
        refreshPlacements();
    }

    /**
     * Confirm a move, addition or ground edit by showing the newly loaded map.
     * @param selected cell to focus after refreshing the data
     * @param message result shown in the status bar
     * @throws IOException if the checked map cannot be opened
     */
    private void editApplied(Cell selected, String message) throws IOException {
        cell = selected;
        loadMap(false);
        status.setText(message + " · checked draft");
    }

    /**
     * Rotate or remove the exact selected placement.
     * @param remove whether to remove instead of rotating
     * @throws IOException if the operation would invalidate the draft
     */
    private void editPlacement(boolean remove) throws IOException {
        int index = selectedPlacement().index();
        if (remove) {
            mapDraft.remove(index);
        } else {
            mapDraft.rotate(index);
        }
        editApplied(cell, remove ? "Removed selected placement" : "Rotated selected placement");
    }

    /**
     * Require an actual selected placement in a visible layer.
     * @return exact entry from the current map and cell
     */
    private Placement selectedPlacement() {
        if (placements.getSelectedItem() instanceof Placement placement) {
            return placement;
        }
        throw new IllegalArgumentException("Select a cell and a visible placement first");
    }

    /** Rebuild the placement list for the current cell without keeping stale list indices. */
    private void refreshPlacements() {
        placements.removeAllItems();
        if (map != null && cell != null) {
            var decorations = map.terrain().decorations();
            for (int i = 0; i < decorations.size(); i++) {
                var piece = decorations.get(i);
                if (cell.equals(piece.cell()) && shown.get(Layer.of(piece.artwork())).isSelected()) {
                    placements.addItem(new Placement(i, piece));
                }
            }
        }
    }

    /** Show the cell and exact chunk checked by the current map. */
    private void updateCoordinates() {
        coordinates.setText(cell == null ? "Select a cell on the map"
                : "Cell " + cell.x() + ", " + cell.y() + " · chunk "
                + cell.x() / Terrain.CHUNK_SIZE + ", " + cell.y() / Terrain.CHUNK_SIZE);
    }

    /**
     * Start a separate editing session with fresh history and protected input paths.
     * @param world checked project
     * @param root exact input directory
     */
    private void openProject(WorldCatalog world, Path root) {
        draft = new WorldDraft(world);
        sourceRoot = root;
        protectedInputs.clear();
        protectedInputs.add(root);
        originalSource = world;
        saved = world;
        savedPath = root;
        stopPreview();
        perform(() -> {
            reloadMaps(null, true);
            status.setText("Opened " + root);
        });
    }

    /**
     * Refresh the available maps after an operation that can change the catalogue.
     * @param preferred map ID to keep selected when still present
     * @param reset whether to clear the previous cell selection
     * @throws IOException if the selected map cannot be opened
     */
    private void reloadMaps(String preferred, boolean reset) throws IOException {
        refreshing = true;
        maps.removeAllItems();
        draft.catalog().definitions().stream().map(WorldDefinition::address)
                .filter(address -> address.objectType() == Map.class)
                .map(WorldAddress::value).forEach(maps::addItem);
        if (preferred != null) {
            maps.setSelectedItem(preferred);
        }
        refreshing = false;
        loadMap(reset);
    }

    /**
     * Rebuild the checked preview from the exact selected map.
     * @param reset whether to clear the previous cell selection
     * @throws IOException if the map cannot be initialized
     */
    private void loadMap(boolean reset) throws IOException {
        String entry = reset ? null : (String) entries.getSelectedItem();
        mapDraft = maps.getSelectedItem() == null ? null : new MapDraft(draft, selectedMap());
        if (mapDraft != null) {
            locked.forEach((layer, box) -> mapDraft.lock(layer, box.isSelected()));
        }
        map = mapDraft == null ? null : mapDraft.map();
        if (reset || map == null || cell != null && !map.contains(cell)) {
            cell = null;
        }
        canvas.display(map, cell);
        updateCoordinates();
        refreshPlacements();
        entries.removeAllItems();
        if (map != null) {
            entries.addItem("start");
            map.entries().keySet().stream().sorted().forEach(entries::addItem);
            if (entry != null) {
                entries.setSelectedItem(entry);
            }
        }
        sourceLabel.setText((draft.catalog() == saved ? "" : "* ") + sourceRoot);
    }

    /**
     * Resolve the exact map address selected in the workbench.
     * @return map chosen for editing or preview
     * @throws IllegalArgumentException if no map is selected
     */
    private WorldAddress selectedMap() {
        if (maps.getSelectedItem() instanceof String address) {
            return new WorldAddress(address);
        }
        throw new IllegalArgumentException("Select a map first");
    }

    /**
     * Move the entire checked draft history forward or backward.
     * @param forward whether to redo instead of undoing
     * @throws IOException if the restored world cannot be displayed
     */
    private void history(boolean forward) throws IOException {
        String previousMap = (String) maps.getSelectedItem();
        boolean moved = forward ? draft.redo() : draft.undo();
        if (moved) {
            reloadMaps(previousMap, true);
        }
        status.setText(forward ? (moved ? "Redone" : "Nothing to redo") : (moved ? "Undone" : "Nothing to undo"));
    }

    /**
     * Open a new local project or a separately exported working copy.
     * @throws IOException if the selected local project is invalid
     */
    private void openSelectedWorld() throws IOException {
        var path = choose(false, JFileChooser.FILES_AND_DIRECTORIES);
        if (path == null || !mayDiscard()) {
            return;
        }
        Path root = WorldFolder.inputRoot(path);
        openProject(WorldFolder.read(root), root);
    }

    /**
     * Export the whole validated draft to a new directory outside protected inputs.
     * @throws IOException if an input changed or publication is unsafe or cannot be completed
     */
    private void export() throws IOException {
        var output = choose(true, JFileChooser.DIRECTORIES_ONLY);
        if (output != null) {
            var requiredInputs = new LinkedHashMap<>(draft.importedInputs());
            requiredInputs.put(sourceRoot, originalSource);
            new DefinitionDraft(draft).export(requiredInputs, protectedInputs, output);
            saved = draft.catalog();
            savedPath = output.toAbsolutePath().normalize();
            sourceLabel.setText(sourceRoot.toString());
            status.setText("Exported checked working copy: " + savedPath);
        }
    }

    /**
     * Open the definition inspector on the shared draft and refresh the map on return.
     * @throws IOException if the current checked map cannot be restored for display
     */
    private void editDefinitions() throws IOException {
        new DefinitionWorkbench(window, draft).show();
        reloadMaps((String) maps.getSelectedItem(), false);
        status.setText("Returned from definitions and balancing");
    }

    /**
     * Apply existing data-only edit files to definition entries in the shared history.
     * Map edits stay with the grid tools so the layer locks apply.
     * @throws IOException if the edit or its dependencies are invalid
     */
    private void applyCatalogue() throws IOException {
        var file = choose(false, JFileChooser.FILES_ONLY);
        if (file != null) {
            draft.applyCatalogue(file);
            reloadMaps((String) maps.getSelectedItem(), false);
            status.setText("Applied checked definition edit");
        }
    }

    /**
     * Import a checked catalog as a single reversible project operation.
     * @throws IOException if the input, identities or merged project are invalid
     */
    private void importWorld() throws IOException {
        var input = choose(false, JFileChooser.FILES_AND_DIRECTORIES);
        if (input != null) {
            Path root = WorldFolder.inputRoot(input);
            var previous = root.equals(sourceRoot) ? originalSource : draft.importedInputs().get(root);
            if (previous != null) {
                DefinitionDraft.requireOriginal(root, previous);
                return;
            }
            var incoming = WorldFolder.read(root);
            var prior = draft.catalog();
            draft.merge(incoming, root);
            protectedInputs.add(root);
            if (draft.catalog() == prior) {
                status.setText("Import already present in the checked draft");
                return;
            }
            reloadMaps((String) maps.getSelectedItem(), false);
            status.setText("Imported checked definitions");
        }
    }

    /**
     * Start a server preview from the last saved directory, or stop the running one.
     * @throws IllegalArgumentException if there is no valid map or entry selection
     */
    private void togglePreview() {
        if (previewWorker != null) {
            stopPreview();
            return;
        }
        var selection = selectedMap();
        var entry = (String) entries.getSelectedItem();
        if (entry == null) {
            throw new IllegalArgumentException("Select a named preview entry");
        }
        int selectedPort = ((Number) port.getValue()).intValue();
        Path input = savedPath;
        preview.setText("Stop preview");
        status.setText("Starting saved preview at 127.0.0.1:" + selectedPort + " · see terminal for setup");
        previewWorker = Thread.ofPlatform().name("offline-world-preview").start(() -> {
            String result = "Preview stopped";
            try {
                var world = WorldFolder.read(input);
                if (!Thread.currentThread().isInterrupted()) {
                    WorldPreview.run(world, selection, entry, selectedPort, System.out);
                }
            } catch (IOException | IllegalArgumentException failure) {
                if (!Thread.currentThread().isInterrupted()) {
                    result = "Preview: " + failure.getMessage();
                }
            }
            String message = result;
            SwingUtilities.invokeLater(() -> {
                previewWorker = null;
                preview.setEnabled(true);
                preview.setText("Start saved preview");
                status.setText(message);
            });
        });
    }

    /** Interrupt and wait asynchronously for the isolated runner to finish normal cleanup. */
    private void stopPreview() {
        if (previewWorker != null && preview.isEnabled()) {
            preview.setEnabled(false);
            previewWorker.interrupt();
        }
    }

    /**
     * Ask before replacing an unsaved draft with a different world.
     * @return whether the requested transition may proceed
     */
    private boolean mayDiscard() {
        return draft.catalog() == saved || JOptionPane.showConfirmDialog(window,
                "This draft has changes since the last opened or exported copy. Discard them?",
                "Discard working draft", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
    }

    /**
     * Select a local authoring path through the desktop file chooser.
     * @param save whether to open the destination chooser
     * @param mode selectable path kinds
     * @return selected path or null on cancel
     */
    private Path choose(boolean save, int mode) {
        var chooser = new JFileChooser(sourceRoot.toFile());
        chooser.setFileSelectionMode(mode);
        int result = save ? chooser.showSaveDialog(window) : chooser.showOpenDialog(window);
        return result == JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile().toPath() : null;
    }

    /**
     * Present validation errors while keeping the previous checked display and draft.
     * @param action one checked operation on the desktop event thread
     */
    private void perform(Edit action) {
        try {
            action.run();
        } catch (IOException | IllegalArgumentException | ArithmeticException problem) {
            status.setText("Rejected: " + problem.getMessage());
            JOptionPane.showMessageDialog(window, problem.getMessage(), "Edit rejected", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** Event-thread command that may read or publish a local checked draft. */
    @FunctionalInterface
    private interface Edit {
        /**
         * Execute the operation.
         * @throws IOException if validation or local persistence rejects the request
         */
        void run() throws IOException;
    }

    /** Four mouse tools using the same map-cell coordinates. */
    private enum Tool {
        /** Inspect a cell. */
        SELECT("Select cell"),
        /** Add a new visual placement. */
        PLACE("Place stock piece"),
        /** Paint checked terrain. */
        PAINT("Paint terrain"),
        /** Move the exact selected placement to a new cell. */
        MOVE("Move selected piece");

        /** Author-facing selector label. */
        private final String label;

        /**
         * Label one map tool.
         * @param label visible text
         */
        Tool(String label) {
            this.label = label;
        }

        /** {@inheritDoc} */
        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * A current placement selector entry qualified by its stable list order.
     * @param index exact slot in the latest checked map
     * @param decoration displayed appearance and authored orientation
     */
    private record Placement(int index, Decoration decoration) {
        /** {@inheritDoc} */
        @Override
        public String toString() {
            return decoration.artwork() + " · " + (decoration.turns() * 90) + "°";
        }
    }
}
