package de.jadventure.application.world.authoring;

import de.jadventure.application.world.Persistence;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.NpcBalance;
import de.jadventure.business.world.npc.NpcTemplate;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Compare one checked NPC template's balance, original appearance and a class trial.
 *
 * <p>Point redistribution is a transient proposal. Apply a valid proposal as
 * one checked edit before opening a trial. Failed redistribution keeps the
 * last proposal and disables Apply. Locks stay in this dialog and leave saved
 * attributes untouched. {@link WorldBalance} runs the chosen class and
 * equipment through the real combat services in a fresh store.</p>
 */
final class BalanceWorkbench {
    /** Modality keeps the displayed snapshot fixed during authoring. */
    private final JDialog window;
    /** Shared checked history also used by the map canvas and definition views. */
    private final WorldDraft draft;
    /** Checked edit bridge for the selected template. */
    private final DefinitionDraft definitions;
    /** Manifest identity retained across changes in address. */
    private final UUID identity;
    /** Text output of the last budget, trial or mapping operation. */
    private final JTextArea output = new JTextArea(14, 65);
    /** Locks and values in fixed axis order. */
    private final TreeMap<String, Axis> axes = new TreeMap<>();
    /** Command for applying the complete validated proposal. */
    private final JButton apply = new JButton("Apply checked allocation");
    /** Restores the checked allocation without changing the draft. */
    private final JButton reload = new JButton("Reload checked allocation");
    /** Command for running the selected checked encounter. */
    private final JButton run = new JButton("Run isolated trial");
    /** Command for the normal native phase renderer. */
    private final JButton show = new JButton("Open native animal preview");
    /** Exact candidate placements of the selected template. */
    private final JComboBox<Encounter> encounters = new JComboBox<>();
    /** Named start defined by the selected encounter's map. */
    private final JComboBox<String> entries = new JComboBox<>();
    /** Profession used by the selected trial. */
    private final JComboBox<Profession> classes = new JComboBox<>(Profession.values());
    /** Available stock starter kit or exact authored weapon. */
    private final JComboBox<String> equipment = new JComboBox<>();
    /** Synthetic level of the independent participant. */
    private final JSpinner level = new JSpinner(new SpinnerNumberModel(1, 1, Career.CAP, 1));
    /** Exact seed read by the stable world trial. */
    private final JSpinner seed = new JSpinner(new SpinnerNumberModel(770L, null, null, 1L));
    /** Author-selected ordinary visual phase of the original rig. */
    private final JComboBox<AnimalDraftPreview.Phase> phases = new JComboBox<>(AnimalDraftPreview.Phase.values());
    /** Normalized visual phase position in whole percent. */
    private final JSpinner progress = new JSpinner(new SpinnerNumberModel(50, 0, 100, 1));
    /** Validation and action state visible without resizing the output. */
    private final JLabel status = new JLabel();
    /** Temporarily owned native client process worker. */
    private Thread animationWorker;
    /** Last successfully redistributed allocation. */
    private NpcBalance proposal;
    /** Suppresses change listeners when restoring checked and redistributed values. */
    private boolean refreshing;
    /** Indicates an impossible or unchecked budget must be corrected or discarded. */
    private boolean pending;
    /** Detached trial worker, confined to this dialog and cancelled when it closes. */
    private Thread trialWorker;

    /**
     * Bind the comparison and editor controls to a checked NPC template.
     * @param owner active definition workbench
     * @param draft checked project and history
     * @param definitions current definition inspector projection
     * @param identity selected template UUID
     * @throws IOException if a selected candidate cannot be restored
     */
    BalanceWorkbench(JDialog owner, WorldDraft draft, DefinitionDraft definitions, UUID identity) throws IOException {
        this.draft = draft;
        this.definitions = definitions;
        this.identity = identity;
        window = new JDialog(owner, "JAdventure V2 · " + definitions.definition(identity).address().value(), true);
        window.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            /** {@inheritDoc} */
            @Override
            public void windowClosing(WindowEvent event) {
                if (!pending || JOptionPane.showConfirmDialog(window,
                        "Discard the unvalidated allocation and keep the last checked draft?",
                        "Discard proposed allocation", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION) {
                    window.dispose();
                }
            }
        });
        var page = new JPanel(new BorderLayout(8, 8));
        page.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        page.add(budgetControls(), BorderLayout.WEST);
        page.add(trialControls(), BorderLayout.NORTH);
        page.add(animalControls(), BorderLayout.SOUTH);
        output.setEditable(false);
        output.setLineWrap(true);
        output.setWrapStyleWord(true);
        page.add(new JScrollPane(output), BorderLayout.CENTER);
        window.setContentPane(page);
        window.setMinimumSize(new Dimension(790, 520));
        window.setSize(1030, 660);
        window.setLocationRelativeTo(owner);
        populateScenario();
        reset();
    }

    /** Display the modal comparison and cancel both owned workers on return. */
    void show() {
        try {
            window.setVisible(true);
        } finally {
            if (animationWorker != null) {
                animationWorker.interrupt();
            }
            if (trialWorker != null) {
                trialWorker.interrupt();
            }
        }
    }

    /**
     * Present whole-point controls with common server limits and local locks.
     * @return the budget columns and Apply controls
     */
    private JPanel budgetControls() {
        var panel = new JPanel(new BorderLayout(4, 6));
        panel.setBorder(BorderFactory.createTitledBorder("Allocate exactly 100 points"));
        var grid = new JPanel(new GridLayout(0, 4, 5, 6));
        for (String column : new String[]{"Axis", "Points", "Limits", "Lock"}) {
            grid.add(new JLabel(column));
        }
        for (String axis : new java.util.TreeSet<>(NpcBalance.REFERENCE.keySet())) {
            var range = NpcBalance.range(axis);
            var input = new JSpinner(new SpinnerNumberModel(NpcBalance.REFERENCE.get(axis).intValue(), 0, 100, 1));
            input.getAccessibleContext().setAccessibleName(axis + " points");
            var lock = new JCheckBox();
            lock.getAccessibleContext().setAccessibleName("Lock " + axis);
            axes.put(axis, new Axis(input, lock));
            input.addChangeListener(event -> redistribute(axis));
            lock.addActionListener(event -> input.setEnabled(!lock.isSelected()));
            grid.add(new JLabel(axis));
            grid.add(input);
            grid.add(new JLabel(range.minimum() + "–" + range.maximum()));
            grid.add(lock);
        }
        var buttons = new JPanel(new GridLayout(0, 1, 4, 5));
        apply.addActionListener(event -> perform(this::apply));
        buttons.add(apply);
        reload.addActionListener(event -> perform(this::reset));
        buttons.add(reload);
        panel.add(grid, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    /**
     * Present exact deterministic scenario controls.
     * @return encounter, entry, class, gear and fixed seed controls
     */
    private JPanel trialControls() {
        var panel = new JPanel(new GridLayout(0, 1));
        panel.setBorder(BorderFactory.createTitledBorder("Isolated combat trial"));
        var selection = new JPanel(new FlowLayout(FlowLayout.LEFT));
        selection.add(new JLabel("Encounter"));
        selection.add(encounters);
        selection.add(new JLabel("Entry"));
        selection.add(entries);
        selection.add(new JLabel("Class"));
        selection.add(classes);
        selection.add(new JLabel("Equipment"));
        selection.add(equipment);
        var setup = new JPanel(new FlowLayout(FlowLayout.LEFT));
        setup.add(new JLabel("Level"));
        setup.add(level);
        setup.add(new JLabel("Seed"));
        setup.add(seed);
        run.addActionListener(event -> perform(this::startTrial));
        setup.add(run);
        panel.add(selection);
        panel.add(setup);
        return panel;
    }

    /**
     * Expose exact original model inspection and visible diagnostics.
     * @return native phase sampler controls
     */
    private JPanel animalControls() {
        var panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder("Original animal phase"));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(new JLabel("Phase"));
        controls.add(phases);
        controls.add(new JLabel("Percent"));
        controls.add(progress);
        show.addActionListener(event -> perform(this::showAnimal));
        controls.add(show);
        panel.add(controls, BorderLayout.NORTH);
        panel.add(status, BorderLayout.SOUTH);
        return panel;
    }

    /**
     * Read exact placement and starter or authored weapon choices from the checked candidate.
     * @throws IOException if a candidate definition cannot be restored
     */
    private void populateScenario() throws IOException {
        String npc = definitions.definition(identity).address().value();
        var persistence = new Persistence(draft.catalog().newIsolatedStore());
        equipment.addItem(WorldBalance.CLASS_STARTER);
        equipment.addItem("bare");
        for (var entry : draft.catalog().definitions()) {
            WorldAddress address = entry.address();
            if (address.objectType() == ItemTemplate.class) {
                ItemTemplate item = persistence.load(address.storeId());
                if (item.kind() == ItemTemplate.Kind.SWORD || item.kind() == ItemTemplate.Kind.TWO_HANDED) {
                    equipment.addItem(address.value());
                }
            } else if (address.objectType() == Map.class) {
                Map map = persistence.load(address.storeId());
                var names = new ArrayList<String>();
                if (!map.entries().containsKey("start")) {
                    names.add("start");
                }
                names.addAll(map.entries().keySet().stream().sorted().toList());
                map.npcPlacements().stream().filter(placement -> placement.templateId().equals(npc))
                        .forEach(placement -> encounters.addItem(new Encounter(address, placement.id(), java.util.List.copyOf(names))));
            }
        }
        encounters.addActionListener(event -> useEntries());
        useEntries();
    }

    /** Refresh the named entries for the exact selected encounter map. */
    private void useEntries() {
        entries.removeAllItems();
        if (encounters.getSelectedItem() instanceof Encounter encounter) {
            encounter.entries().forEach(entries::addItem);
        }
    }

    /**
     * Produce a valid new proposal while preserving every currently locked axis.
     * @param axis changed input, temporarily shown even if impossible
     */
    private void redistribute(String axis) {
        if (refreshing) {
            return;
        }
        pending = true;
        run.setEnabled(false);
        try {
            Set<String> locked = axes.keySet().stream().filter(key -> axes.get(key).lock().isSelected())
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            proposal = DefinitionDraft.allocate(proposal, locked, axis, (Integer) axes.get(axis).input().getValue());
            displayProposal();
            apply.setEnabled(true);
            status.setText("100 points allocated · apply to validate the complete candidate");
        } catch (IllegalArgumentException problem) {
            displayProposal();
            apply.setEnabled(false);
            status.setText("Allocation rejected");
            display(problem.getMessage());
        }
    }

    /** Project the last valid whole allocation into each editable spinner. */
    private void displayProposal() {
        refreshing = true;
        try {
            axes.forEach((key, axis) -> axis.input().setValue(proposal.shares().get(key)));
        } finally {
            refreshing = false;
        }
    }

    /**
     * Apply the checked budget to the shared whole-world history.
     * @throws IOException if behavior cost or another world rule rejects the proposal
     */
    private void apply() throws IOException {
        definitions.setBudget(identity, proposal);
        reset();
    }

    /** Discard transient entries and show the draft's checked allocation or legacy reference. */
    private void reset() {
        var current = definitions.definition(identity);
        proposal = definitions.allocation(identity);
        displayProposal();
        pending = false;
        apply.setEnabled(!draft.catalog().resolved().get(current.address().storeId()).values().containsKey("balance"));
        run.setEnabled(trialWorker == null && animationWorker == null && encounters.getItemCount() > 0);
        status.setText(apply.isEnabled() ? "Legacy definition · reference budget proposed"
                : "Checked allocation · total 100 points");
        display("Reference allocation " + new TreeMap<>(NpcBalance.REFERENCE) + "\n\n"
                + (apply.isEnabled() ? "Legacy NPC: the reference allocation is a proposed starting point."
                : "Candidate allocation " + new TreeMap<>(proposal.shares())));
    }

    /**
     * Compare the exact checked template and run ordinary combat in a detached seeded environment.
     * @throws IOException if the template or selected definition is unavailable
     */
    private void startTrial() throws IOException {
        if (pending || !(encounters.getSelectedItem() instanceof Encounter encounter) || entries.getSelectedItem() == null) {
            throw new IllegalArgumentException("Apply the checked allocation and select an encounter and entry");
        }
        var snapshot = draft.catalog();
        var address = definitions.definition(identity).address();
        var setup = new WorldBalance.Setup(encounter.map(), (String) entries.getSelectedItem(), encounter.placement(),
                (Integer) level.getValue(), (Long) seed.getValue(), 1, (String) equipment.getSelectedItem());
        var profession = (Profession) classes.getSelectedItem();
        var persistence = new Persistence(snapshot.newIsolatedStore());
        NpcTemplate template = persistence.load(address.storeId());
        var map = persistence.<Map>load(encounter.map().storeId());
        var placement = map.npcPlacements().stream().filter(entry -> entry.id().equals(encounter.placement())).findFirst().orElseThrow();
        trialControlsEnabled(false);
        status.setText("Running checked isolated trial…");
        trialWorker = Thread.ofVirtual().name("offline-balance-trial").start(() -> {
            try (var bytes = new ByteArrayOutputStream(); var text = new PrintStream(bytes, false, StandardCharsets.UTF_8)) {
                if (template.balance().isPresent()) {
                    text.println("Candidate budget " + new TreeMap<>(template.balance().orElseThrow().shares()));
                    for (int spawn = placement.habitat().minimumLevel(); spawn <= placement.habitat().maximumLevel(); spawn++) {
                        var stats = template.assess(spawn).orElseThrow();
                        text.println("Opponent level " + spawn + " · reference " + stats.reference() + " · effective "
                                + stats.effective() + " · behavior cost " + stats.behaviorCost());
                    }
                } else {
                    text.println("Legacy absolute health " + template.maxHealth());
                }
                WorldBalance.selectedTrial(snapshot, setup, profession, text);
                trialEnded(bytes.toString(StandardCharsets.UTF_8), "Isolated trial complete");
            } catch (IOException | RuntimeException problem) {
                if (!Thread.currentThread().isInterrupted()) {
                    trialEnded(problem.getMessage(), "Isolated trial rejected");
                }
            }
        });
    }

    /**
     * Keep the checked inputs and budget controls stable until the running trial reports its result.
     * @param enabled whether the author can change the selected candidate or starting conditions
     */
    private void trialControlsEnabled(boolean enabled) {
        for (var control : java.util.List.of(encounters, entries, classes, equipment, level, seed, phases, progress, reload)) {
            control.setEnabled(enabled);
        }
        run.setEnabled(enabled && !pending && encounters.getItemCount() > 0);
        show.setEnabled(enabled && animationWorker == null);
        apply.setEnabled(enabled && !pending && !draft.catalog().resolved()
                .get(definitions.definition(identity).address().storeId()).values().containsKey("balance"));
        axes.values().forEach(axis -> {
            axis.lock().setEnabled(enabled);
            axis.input().setEnabled(enabled && !axis.lock().isSelected());
        });
    }

    /**
     * Restore the controls after the detached simulation has completed.
     * @param report ordinary server confirmations or the exact rejection
     * @param message short current status
     */
    private void trialEnded(String report, String message) {
        SwingUtilities.invokeLater(() -> {
            trialWorker = null;
            if (window.isDisplayable()) {
                trialControlsEnabled(true);
                status.setText(message);
                display(report);
            }
        });
    }

    /**
     * Resolve the selected animal and launch its existing original-art sampling path.
     * @throws IOException if its template cannot be loaded
     */
    private void showAnimal() throws IOException {
        var phase = (AnimalDraftPreview.Phase) phases.getSelectedItem();
        var address = definitions.definition(identity).address();
        var sample = AnimalDraftPreview.sample(draft.catalog(), address, phase);
        int percent = (Integer) progress.getValue();
        show.setEnabled(false);
        run.setEnabled(false);
        status.setText("Opening " + sample.species() + " / " + phase + " at " + percent + "%");
        animationWorker = Thread.ofPlatform().name("offline-animal-preview").start(() -> {
            String result = "Animal preview closed";
            try {
                AnimalDraftPreview.show(sample, phase, percent);
            } catch (IOException problem) {
                result = problem.getMessage();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            String message = result;
            SwingUtilities.invokeLater(() -> {
                animationWorker = null;
                if (window.isDisplayable()) {
                    show.setEnabled(true);
                    run.setEnabled(!pending && encounters.getItemCount() > 0);
                    status.setText(message);
                }
            });
        });
    }

    /**
     * Run a checked authoring action and display any exact validation cause.
     * @param action checked local command
     */
    private void perform(Action action) {
        try {
            action.run();
        } catch (IOException | IllegalArgumentException | ArithmeticException problem) {
            display(problem.getMessage());
            JOptionPane.showMessageDialog(window, problem.getMessage(), "Candidate rejected", JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Show the current operations report from its first line.
     * @param text complete report or validation cause
     */
    private void display(String text) {
        output.setText(text);
        output.setCaretPosition(0);
    }

    /** Spinner and lock state for one exact budget axis.
     * @param input whole-point control
     * @param lock whether subsequent candidate redistribution must hold its accepted value
     */
    private record Axis(JSpinner input, JCheckBox lock) {
    }

    /** Exact map encounter selectable for the current template.
     * @param map checked map address
     * @param placement stable authored opponent placement
     * @param entries nearby or other start names on this map
     */
    private record Encounter(WorldAddress map, String placement, java.util.List<String> entries) {
        /** {@inheritDoc} */
        @Override
        public String toString() {
            return map.value() + "/" + placement;
        }
    }

    /** Command acting synchronously on the Swing event thread. */
    @FunctionalInterface
    private interface Action {
        /**
         * Execute the checked callback.
         * @throws IOException if checked input or local output is unavailable
         */
        void run() throws IOException;
    }
}
