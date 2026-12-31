package de.jadventure.application.world.authoring;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTree;
import javax.swing.ListSelectionModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Display the checked project tree alongside stable-identity definition tabs.
 *
 * <p>Inspect a local and resolved value in one row. Open the source of an
 * inherited value from the row to compare both definitions. Every accepted
 * field change, reset or typed rename refreshes all open tabs from
 * {@link DefinitionDraft} and participates in the map editor's shared history.</p>
 */
final class DefinitionWorkbench {
    /** Editor owns this scoped modal view and keeps a single catalogue open. */
    private final JDialog window;
    /** Shared catalogue and checked edit operations. */
    private final WorldDraft draft;
    /** Definition projections built from the same current checked world. */
    private final DefinitionDraft definitions;
    /** Typed groups of all currently available project entries. */
    private final JTree tree = new JTree();
    /** Definition identities corresponding to the visible tabs, in display order. */
    private final ArrayList<UUID> open = new ArrayList<>();
    /** Selected views, simultaneously kept as the draft advances. */
    private final JTabbedPane tabs = new JTabbedPane();
    /** Result of the latest checked operation. */
    private final JLabel status = new JLabel("Double-click a definition to open its fields");

    /**
     * Create a scoped view of the existing workbench draft.
     * @param owner main world editor
     * @param draft checked project and shared history
     */
    DefinitionWorkbench(JFrame owner, WorldDraft draft) {
        this.draft = draft;
        definitions = new DefinitionDraft(draft);
        window = new JDialog(owner, "JAdventure V2 · Definitions and balancing", true);
        window.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        var page = new JPanel(new BorderLayout(8, 8));
        page.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(action("Open selected", () -> {
            if (tree.getLastSelectedPathComponent() instanceof DefaultMutableTreeNode node
                    && node.getUserObject() instanceof Choice choice) {
                open(choice.identity());
            }
        }));
        controls.add(action("Close tab", this::closeTab));
        controls.add(action("Undo", () -> history(false)));
        controls.add(action("Redo", () -> history(true)));
        page.add(controls, BorderLayout.NORTH);
        tree.addMouseListener(new MouseAdapter() {
            /** {@inheritDoc} */
            @Override
            public void mouseClicked(MouseEvent event) {
                var path = tree.getPathForLocation(event.getX(), event.getY());
                if (event.getClickCount() == 2 && path != null
                        && path.getLastPathComponent() instanceof DefaultMutableTreeNode node
                        && node.getUserObject() instanceof Choice choice) {
                    perform(() -> open(choice.identity()));
                }
            }
        });
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(tree), tabs);
        split.setDividerLocation(230);
        page.add(split, BorderLayout.CENTER);
        page.add(status, BorderLayout.SOUTH);
        window.setContentPane(page);
        window.setMinimumSize(new Dimension(790, 470));
        window.setSize(1070, 670);
        window.setLocationRelativeTo(owner);
    }

    /** Display the modal view and return after the author closes it. */
    void show() {
        perform(() -> refresh(null));
        window.setVisible(true);
    }

    /**
     * Add or focus a tab by identity, independent of its current address.
     * @param identity manifest UUID selected by a tree node or field origin
     * @throws IOException if a field cannot be encoded for display
     */
    private void open(UUID identity) throws IOException {
        if (!open.contains(identity)) {
            open.add(identity);
        }
        refresh(identity);
    }

    /**
     * Drop the selected tab without changing the project's state.
     * @throws IOException if another open field cannot be displayed
     */
    private void closeTab() throws IOException {
        int selected = tabs.getSelectedIndex();
        if (selected >= 0) {
            open.remove(selected);
            refresh(open.isEmpty() ? null : open.get(Math.min(selected, open.size() - 1)));
        }
    }

    /**
     * Move the project history and rebind all existing tabs to their restored identities.
     * @param forward whether to redo
     * @throws IOException if a restored field cannot be displayed
     */
    private void history(boolean forward) throws IOException {
        int selected = tabs.getSelectedIndex();
        boolean moved = forward ? draft.redo() : draft.undo();
        refresh(selected < 0 ? null : open.get(selected));
        status.setText(moved ? (forward ? "Redone in shared draft" : "Undone in shared draft") : "No history in that direction");
    }

    /**
     * Rebuild the grouped tree and all tab content from the current checked world.
     * @param selected tab identity to retain or open
     * @throws IOException if a field cannot be encoded for display
     */
    private void refresh(UUID selected) throws IOException {
        var root = new DefaultMutableTreeNode("World project");
        var groups = new TreeMap<String, DefaultMutableTreeNode>();
        var byIdentity = new java.util.HashMap<UUID, WorldDefinition>();
        for (var entry : draft.catalog().definitions()) {
            var address = entry.address().value();
            var group = groups.computeIfAbsent(address.substring(0, address.indexOf(':')), DefaultMutableTreeNode::new);
            group.add(new DefaultMutableTreeNode(new Choice(entry.identity(), address)));
            byIdentity.put(entry.identity(), entry);
        }
        groups.values().forEach(root::add);
        tree.setModel(new DefaultTreeModel(root));
        for (int row = 0; row < tree.getRowCount(); row++) {
            tree.expandRow(row);
        }
        tabs.removeAll();
        for (var identity : open) {
            var entry = byIdentity.get(identity);
            if (entry == null) {
                tabs.addTab("Removed definition", new JLabel("This identity is absent in the current draft: " + identity));
            } else {
                tabs.addTab(entry.address().value(), inspector(entry));
            }
        }
        if (selected != null && open.contains(selected)) {
            tabs.setSelectedIndex(open.indexOf(selected));
        }
    }

    /**
     * Pair stored and resolved fields with their exact source and editing controls.
     * @param entry current manifest entry bound to the tab
     * @return inspection and modification controls
     * @throws IOException if a field cannot be encoded for display
     */
    private JPanel inspector(WorldDefinition entry) throws IOException {
        UUID identity = entry.identity();
        var rows = definitions.fields(identity);
        var columns = new Object[]{"Field", "Local JSON", "Effective JSON", "Defined by", "Origin"};
        var tableModel = new DefaultTableModel(columns, 0) {
            /** {@inheritDoc} */
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        for (var row : rows) {
            tableModel.addRow(new Object[]{row.key(), DefinitionDraft.json(row.local(), false),
                    DefinitionDraft.json(row.effective(), false), row.owner(), row.origin()});
        }
        var table = new JTable(tableModel);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(1).setPreferredWidth(180);
        table.getColumnModel().getColumn(2).setPreferredWidth(180);
        var panel = new JPanel(new BorderLayout(7, 7));
        panel.add(new JLabel("  " + entry.address().value() + "  ·  " + entry.origin() + "  ·  " + entry.license()), BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        var tools = new JPanel(new FlowLayout(FlowLayout.LEFT));
        tools.add(action("Inspect / edit field…", () -> {
            int row = table.getSelectedRow();
            if (row >= 0) {
                var field = rows.get(row);
                editField(entry, field);
            }
        }));
        tools.add(action("Add local field…", () -> {
            String key = JOptionPane.showInputDialog(window, "Exact attribute key");
            if (key != null) {
                if (rows.stream().anyMatch(field -> field.key().equals(key))) {
                    throw new IllegalArgumentException("Select the existing " + key + " field to edit it");
                }
                editField(entry, new DefinitionDraft.Field(key, null, null, entry.address().value(), entry.origin()));
            }
        }));
        tools.add(action("Reset local value", () -> {
            int row = table.getSelectedRow();
            if (row >= 0 && rows.get(row).local() != null) {
                definitions.reset(identity, rows.get(row).key());
                refresh(identity);
                status.setText("Reset /" + rows.get(row).key() + " and resolved the checked project");
            }
        }));
        tools.add(action("Open linked definition", () -> {
            int row = table.getSelectedRow();
            if (row >= 0) {
                var field = rows.get(row);
                Object value = field.effective() == null ? field.local() : field.effective();
                String target = field.owner().equals(entry.address().value()) && value instanceof String link
                        ? link : field.owner();
                if (target.equals(entry.address().value())) {
                    throw new IllegalArgumentException("No definition link in this field");
                }
                var linked = draft.catalog().definitions().stream().filter(candidate -> candidate.address().value().equals(target))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("No definition link in this field"));
                open(linked.identity());
            }
        }));
        tools.add(action("Rename…", () -> rename(entry)));
        if (entry.address().value().startsWith("npc:")) {
            tools.add(action("Balance and preview…", () -> {
                new BalanceWorkbench(window, draft, definitions, identity).show();
                refresh(identity);
            }));
        }
        panel.add(tools, BorderLayout.SOUTH);
        return panel;
    }

    /**
     * Show complete JSON for one field and accept it only through the checked draft.
     * @param entry current definition
     * @param field field projection, possibly an empty new key
     * @throws IOException if a field cannot be displayed or a checked candidate fails
     */
    private void editField(WorldDefinition entry, DefinitionDraft.Field field) throws IOException {
        var editor = new JTextArea(DefinitionDraft.json(field.local() == null ? field.effective() : field.local(), true), 14, 52);
        var scroll = new JScrollPane(editor);
        if (!DefinitionDraft.editable(entry, field.key())) {
            editor.setEditable(false);
            JOptionPane.showMessageDialog(window, scroll, entry.address().value() + " /" + field.key(), JOptionPane.PLAIN_MESSAGE);
            return;
        }
        String title = entry.address().value() + " /" + field.key();
        while (JOptionPane.showConfirmDialog(window, scroll, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                definitions.set(entry.identity(), field.key(), editor.getText());
            } catch (IOException | IllegalArgumentException | ArithmeticException problem) {
                rejected(problem);
                continue;
            }
            refresh(entry.identity());
            status.setText("Applied " + title);
            break;
        }
    }

    /**
     * Preserve the tab identity while one validated operation rewrites typed references.
     * @param entry definition whose current address changes
     * @throws IOException if the renamed catalogue cannot be validated or displayed
     */
    private void rename(WorldDefinition entry) throws IOException {
        String replacement = JOptionPane.showInputDialog(window, "New address of the same type", entry.address().value());
        if (replacement != null && !replacement.equals(entry.address().value())) {
            var references = definitions.rename(entry.identity(), replacement);
            refresh(entry.identity());
            status.setText("Renamed to " + replacement + " · rewritten references: " + references.size());
        }
    }

    /**
     * Bind a command to a button in this workbench.
     * @param label readable action name
     * @param action checked project or display operation
     * @return button connected to the diagnostic handler
     */
    private JButton action(String label, Action action) {
        var button = new JButton(label);
        button.addActionListener(event -> perform(action));
        return button;
    }

    /**
     * Report validation failures from local GUI commands.
     * @param action operation to run on the Swing event thread
     */
    private void perform(Action action) {
        try {
            action.run();
        } catch (IOException | IllegalArgumentException | ArithmeticException problem) {
            rejected(problem);
        }
    }

    /**
     * Present the exact cause without changing the checked draft.
     * @param problem authoring or rendering failure
     */
    private void rejected(Exception problem) {
        status.setText("Rejected: " + problem.getMessage());
        JOptionPane.showMessageDialog(window, problem.getMessage(), "Definition operation rejected", JOptionPane.WARNING_MESSAGE);
    }

    /** Stable address presentation in a rebuilt tree.
     * @param identity manifest entry selected by the author
     * @param address current typed address
     */
    private record Choice(UUID identity, String address) {
        /** {@inheritDoc} */
        @Override
        public String toString() {
            return address;
        }
    }

    /** One checked editing or display callback from Swing. */
    @FunctionalInterface
    private interface Action {
        /**
         * Execute the task on the graphical event thread.
         * @throws IOException if a local operation fails
         */
        void run() throws IOException;
    }
}
