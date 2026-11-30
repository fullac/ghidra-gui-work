// 用途：将原生项目树、导航、引用和反编译快照整合进独立工作区。
package local.analysisworkspace;

import java.awt.*;
import java.awt.event.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

import docking.ActionContext;
import docking.DefaultActionContext;
import docking.ComponentProvider;
import docking.WindowPosition;
import docking.action.DockingAction;
import docking.action.DockingActionIf;
import docking.action.MenuData;
import docking.action.ToggleDockingAction;
import docking.widgets.table.GTable;
import ghidra.app.CorePluginPackage;
import ghidra.app.plugin.ProgramPlugin;
import ghidra.app.plugin.core.decompile.DecompilerProvider;
import ghidra.app.services.GoToService;
import ghidra.app.services.NavigationHistoryService;
import ghidra.app.services.ProgramManager;
import ghidra.framework.main.datatree.ProjectDataTreePanel;
import ghidra.framework.model.DomainObjectChangedEvent;
import ghidra.framework.model.DomainObjectListener;
import ghidra.framework.model.DomainFile;
import ghidra.framework.options.SaveState;
import ghidra.framework.plugintool.ComponentProviderAdapter;
import ghidra.framework.plugintool.PluginInfo;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.PluginStatus;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.task.TaskMonitorAdapter;
import local.analysisworkspace.WorkspaceState.Preset;
import local.analysisworkspace.WorkspaceState.Target;

@PluginInfo(status = PluginStatus.HIDDEN, packageName = CorePluginPackage.NAME, category = "Navigation",
    shortDescription = "Single-window workspace shell", description = "Project, navigation, layouts and fixed references for the standalone workspace.",
    servicesRequired = {ProgramManager.class, GoToService.class, NavigationHistoryService.class})
public final class WorkspaceShellPlugin extends ProgramPlugin implements DomainObjectListener {
    private final WorkspaceTool workspace;
    private final PanelProvider toolbar;
    private final PanelProvider project;
    private final PanelProvider relations;
    private final PanelProvider referenceHint;
    private final PanelProvider contextProvider;
    private final ProjectDataTreePanel projectTree;
    private final JLabel context = new JLabel("Open or import a program to start");
    private final JLabel referenceStatus = new JLabel("No fixed reference");
    private final JLabel relationStatus = new JLabel("References follow the current function");
    private final RelationModel relationModel = new RelationModel();
    private final GTable relationTable = new GTable(relationModel);
    private final JComboBox<Preset> presets = new JComboBox<>(Preset.values());
    private final WorkspaceLayout layout;
    private final javax.swing.Timer debounce;
    private final javax.swing.Timer statusTimer;
    private JButton back, forward, pin, clearPin, save, goTo, search;
    private Preset preset = Preset.READ;
    private DecompilerProvider pinned;
    private Target latest;
    private Program observedProgram;
    private SwingWorker<WorkspacePreview.Result, Void> worker;
    private TaskMonitorAdapter monitor;
    private long revision;
    private long navigationRevision;
    private boolean changingPreset;
    private boolean started;

    public WorkspaceShellPlugin(PluginTool tool) {
        super(tool);
        if (!(tool instanceof WorkspaceTool standalone)) {
            throw new IllegalArgumentException("Launch this shell using scripts/ghidra-workspace.sh. Use AnalysisWorkspacePlugin in the original GUI.");
        }
        workspace = standalone;
        projectTree = new ProjectDataTreePanel(tool.getProject().getName(), true, null, null);
        projectTree.setProjectData(tool.getProject().getName(), tool.getProject().getProjectData());
        projectTree.setTreeFilterEnabled(true);
        projectTree.addTreeMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) { openSelectedProgram(); }
            }
        });
        projectTree.getDataTree().getActionMap().put("workspace-open", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { openSelectedProgram(); }
        });
        projectTree.getDataTree().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "workspace-open");
        project = new PanelProvider("Project", projectTree, WindowPosition.LEFT);

        JPanel hint = new JPanel(new GridBagLayout());
        JLabel hintText = new JLabel("Pin a function to keep it here while navigating.");
        hintText.setForeground(WorkspaceTheme.TEXT);
        hint.add(hintText);
        referenceHint = new PanelProvider("Fixed Reference", hint, WindowPosition.RIGHT);

        relationTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        relationTable.setRowHeight(24);
        relationTable.setAutoCreateRowSorter(true);
        relationTable.setAccessibleNamePrefix("Workspace references");
        relationTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) { openSelectedRelation(); }
            }
        });
        relationTable.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "workspace-open");
        relationTable.getActionMap().put("workspace-open", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { openSelectedRelation(); }
        });
        JPanel relationPanel = new JPanel(new BorderLayout());
        relationPanel.add(new JScrollPane(relationTable), BorderLayout.CENTER);
        relationStatus.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        relationPanel.add(relationStatus, BorderLayout.SOUTH);
        relations = new PanelProvider("References / Calls", relationPanel, WindowPosition.BOTTOM);
        toolbar = new PanelProvider("Workspace Toolbar", buildToolbar(), WindowPosition.TOP);
        layout = new WorkspaceLayout(workspace, this);
        JPanel status = new JPanel(new BorderLayout(16, 0));
        status.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        status.add(context, BorderLayout.CENTER);
        status.add(referenceStatus, BorderLayout.EAST);
        status.setMinimumSize(new Dimension(200, 24));
        contextProvider = new PanelProvider("Workspace Context", status, WindowPosition.BOTTOM);
        debounce = new javax.swing.Timer(160, e -> refreshRelations());
        debounce.setRepeats(false);
        statusTimer = new javax.swing.Timer(350, e -> updateControls());
        addMenu("Open or Create Project", "File", "Open or Create Project...", workspace::chooseProject);
        addMenu("Restore Workspace Layout", "Window", "Restore Workspace Layout", () -> selectPreset(preset));
        addMenu("Toggle Workspace Sidebar", "Window", "Toggle Sidebar", layout::toggleSidebar);
        addMenu("Toggle Workspace Bottom", "Window", "Toggle Bottom Panel", layout::toggleBottom);
        addMenu("Pin Workspace Reference", "Window", "Pin Current Function", this::pinCurrent);
        addThemeMenu();
    }

    private void addThemeMenu() {
        var actions = new java.util.EnumMap<WorkspaceTheme.Mode, ToggleDockingAction>(WorkspaceTheme.Mode.class);
        for (var mode : WorkspaceTheme.Mode.values()) {
            ToggleDockingAction action = new ToggleDockingAction("Workspace Theme " + mode.label, getName()) {
                @Override public void actionPerformed(ActionContext context) {
                    WorkspaceTheme.select(mode);
                    actions.forEach((option, item) -> item.setSelected(option == mode));
                }
            };
            action.setMenuBarData(new MenuData(new String[]{"Edit", "Workspace Theme", mode.label}, null, "Workspace"));
            action.setSelected(WorkspaceTheme.preferredMode() == mode);
            actions.put(mode, action);
            tool.addAction(action);
        }
    }

    private JPanel buildToolbar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 5));
        bar.setBackground(WorkspaceTheme.HEADER);
        bar.add(button(tool.getProject().getName() + " ▾", "folder", "Open or create a project", workspace::chooseProject));
        bar.add(button("Import", "import", "Import a binary (I)", () -> invokeNative("Import File")));
        save = button("", "save", "Save program", () -> tool.getService(ProgramManager.class).saveProgram()); bar.add(save);
        separator(bar);
        back = button("", "back", "Back", () -> history(false)); bar.add(back);
        forward = button("", "forward", "Forward", () -> history(true)); bar.add(forward);
        goTo = button("Go to", "target", "Go to address or label (G)", () -> invokeNative("Go To Address/Label")); bar.add(goTo);
        search = button("Search", "search", "Search program text", () -> invokeNative("Search Text")); bar.add(search);
        separator(bar);
        presets.setToolTipText("Arrange the entire workspace");
        presets.addActionListener(e -> { if (started && !changingPreset) { selectPreset((Preset) presets.getSelectedItem()); } });
        bar.add(presets);
        pin = button("Pin reference", "pin", "Keep the current function for comparison", this::pinCurrent); bar.add(pin);
        clearPin = button("Clear", null, "Clear fixed reference", this::clearReference); bar.add(clearPin);
        separator(bar);
        bar.add(button("Sidebar", null, "Show or hide project and symbol panels", () -> layout.toggleSidebar()));
        bar.add(button("Bottom", null, "Show or hide auxiliary panels", () -> layout.toggleBottom()));
        return bar;
    }

    private JButton button(String text, String icon, String tooltip, Runnable action) {
        JButton button = new JButton(text, icon == null ? null : WorkspaceTheme.icon(icon));
        button.setToolTipText(tooltip);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.getAccessibleContext().setAccessibleName(text.isEmpty() ? tooltip : text);
        button.setRequestFocusEnabled(false);
        button.addActionListener(e -> action.run());
        return button;
    }

    private void separator(JPanel bar) {
        JSeparator separator = new JSeparator(SwingConstants.VERTICAL);
        separator.setPreferredSize(new Dimension(1, 23));
        bar.add(separator);
    }

    private void addMenu(String name, String menu, String label, Runnable operation) {
        DockingAction action = new DockingAction(name, getName()) {
            @Override public void actionPerformed(ActionContext context) { operation.run(); }
        };
        action.setMenuBarData(new MenuData(new String[]{menu, label}, null, "Workspace"));
        tool.addAction(action);
    }

    void start(boolean restored) {
        started = true;
        tool.getWindowManager().getComponentProviders(ComponentProvider.class).forEach(p -> {
            if (p != toolbar && p != contextProvider) { p.getComponent().setMinimumSize(new Dimension(140, 90)); }
            switch (p.getName()) {
                case "Symbol Tree" -> p.setTabText("Symbols");
                case "Functions Window" -> p.setTabText("Functions");
                case "DataTypes Provider" -> p.setTabText("Types");
                default -> { }
            }
        });
        if (!restored) { layout.apply(preset); }
        else {
            layout.rememberProviders();
            tool.setDefaultComponent(primaryView());
            tool.getWindowManager().showComponentHeader(toolbar, false);
            tool.getWindowManager().showComponentHeader(contextProvider, false);
        }
        statusTimer.start();
        programActivated(tool.getService(ProgramManager.class).getCurrentProgram());
        updateControls();
    }

    void selectPreset(Preset value) {
        navigationRevision++;
        preset = value;
        changingPreset = true;
        presets.setSelectedItem(value);
        changingPreset = false;
        layout.apply(value);
    }

    void dockNewPanels() { if (started) { layout.dockNewPanels(); } }
    ComponentProvider toolbarProvider() { return toolbar; }
    ComponentProvider contextProvider() { return contextProvider; }
    ComponentProvider referenceHint() { return referenceHint; }
    DecompilerProvider pinned() { return pinned; }
    Preset preset() { return preset; }
    List<WorkspacePreview.Relation> relationRows() { return relationModel.rows; }
    boolean relationsBusy() { return debounce.isRunning() || worker != null; }

    void pinCurrent() {
        DecompilerProvider live = tool.getWindowManager().getComponentProviders(DecompilerProvider.class).stream()
            .filter(DecompilerProvider::isConnected).findFirst().orElse(null);
        if (live == null || latest == null || latest.program().getFunctionManager().getFunctionContaining(latest.address()) == null) { return; }
        clearReference();
        var before = tool.getWindowManager().getComponentProviders(DecompilerProvider.class);
        live.cloneWindow();
        pinned = tool.getWindowManager().getComponentProviders(DecompilerProvider.class).stream()
            .filter(p -> !p.isConnected() && !before.contains(p)).findFirst().orElse(null);
        if (pinned != null) {
            DecompilerProvider reference = pinned;
            SwingUtilities.invokeLater(() -> {
                if (pinned == reference) {
                    reference.setTabText("Fixed reference");
                    selectPreset(Preset.COMPARE);
                    updateControls();
                }
            });
        }
    }

    void clearReference() {
        if (pinned != null) {
            DecompilerProvider old = pinned; pinned = null; old.closeComponent();
        }
        if (started && preset == Preset.COMPARE) { layout.apply(preset); }
        updateControls();
    }

    private void openSelectedProgram() {
        DomainFile file = projectTree.getSelectedDomainFile();
        if (file != null && Program.class.isAssignableFrom(file.getDomainObjectClass())) {
            tool.getService(ProgramManager.class).openProgram(file);
        }
    }

    private void openSelectedRelation() {
        int selected = relationTable.getSelectedRow();
        if (selected >= 0) { navigate(relationModel.rows.get(relationTable.convertRowIndexToModel(selected)).target()); }
    }

    void navigate(Target target) {
        if (target.program().isClosed()) { return; }
        GoToService go = tool.getService(GoToService.class);
        NavigationHistoryService history = tool.getService(NavigationHistoryService.class);
        history.addNewLocation(go.getDefaultNavigatable());
        if (!go.goTo(new ProgramLocation(target.program(), target.address()))) {
            tool.setStatusInfo("No navigable location at " + target.address());
            return;
        }
        history.addNewLocation(go.getDefaultNavigatable());
        revealPrimaryView();
    }

    ComponentProvider primaryView() {
        return preset == Preset.TRACE ? tool.getComponentProvider("Function Graph") :
            preset == Preset.COMPARE ? tool.getWindowManager().getComponentProviders(DecompilerProvider.class).stream()
                .filter(DecompilerProvider::isConnected).findFirst().orElse(null) : tool.getComponentProvider("Listing");
    }

    private void revealPrimaryView() {
        ComponentProvider primary = primaryView();
        if (primary == null) { return; }
        long expected = ++navigationRevision;
        Runnable reveal = () -> SwingUtilities.invokeLater(() -> {
            if (started && expected == navigationRevision && tool.getWindowManager().containsProvider(primary)) {
                tool.showComponentProvider(primary, true);
            }
        });
        // 布局重建是异步的；等待原生组件重新挂入主窗后再选择标签。
        if (primary.getComponent().isDisplayable()) { reveal.run(); }
        else { docking.DockingWindowManager.registerComponentLoadedListener(primary.getComponent(), (manager, provider) -> reveal.run()); }
    }

    void history(boolean next) {
        var go = tool.getService(GoToService.class);
        var history = tool.getService(NavigationHistoryService.class);
        if (next) { history.next(go.getDefaultNavigatable()); }
        else { history.previous(go.getDefaultNavigatable()); }
        revealPrimaryView();
    }

    void invokeNative(String name) {
        ComponentProvider listing = tool.getComponentProvider("Listing");
        ActionContext context = listing == null ? new DefaultActionContext() : listing.getActionContext(null);
        DockingActionIf action = tool.getAllActions().stream().filter(a -> a.getName().equals(name)).findFirst().orElse(null);
        if (action != null && action.isEnabledForContext(context)) { action.actionPerformed(context); }
        else { tool.setStatusInfo("Open a program to use " + name); }
    }

    @Override protected void programActivated(Program program) {
        if (observedProgram != program) {
            if (observedProgram != null) { observedProgram.removeListener(this); }
            observedProgram = program;
            if (program != null) { program.addListener(this); }
        }
        if (program == null) { latest = null; }
        else {
            var location = tool.getService(GoToService.class).getDefaultNavigatable().getLocation();
            var address = location != null && location.getProgram() == program ? location.getAddress() : program.getMinAddress();
            latest = address == null ? null : new Target(program, address);
        }
        if (started) { scheduleReferences(); updateControls(); }
    }

    @Override protected void locationChanged(ProgramLocation location) {
        if (location == null || location.getAddress() == null) { return; }
        latest = new Target(location.getProgram(), location.getAddress());
        if (started) { scheduleReferences(); updateControls(); }
    }

    @Override public void domainObjectChanged(DomainObjectChangedEvent event) {
        SwingUtilities.invokeLater(() -> {
            if (started && event.getSource() == observedProgram) { scheduleReferences(); }
        });
    }

    @Override protected void programClosed(Program program) {
        if (pinned != null && (pinned.getProgram() == program || pinned.getProgram() == null)) { clearReference(); }
        if (latest != null && latest.program() == program) { latest = null; scheduleReferences(); }
    }

    private void scheduleReferences() {
        revision++;
        if (monitor != null) { monitor.cancel(); }
        if (worker != null) { worker.cancel(true); }
        debounce.restart();
    }

    private void refreshRelations() {
        Target target = latest;
        if (target == null || target.program().isClosed()) {
            worker = null; relationModel.setRows(List.of()); relationStatus.setText("Open a program to inspect references"); return;
        }
        long expected = revision;
        Object consumer = new Object();
        TaskMonitorAdapter task = new TaskMonitorAdapter(true);
        monitor = task;
        worker = new SwingWorker<>() {
            @Override protected WorkspacePreview.Result doInBackground() throws Exception {
                target.program().addConsumer(consumer);
                try { return WorkspacePreview.relations(target, task); }
                finally { target.program().release(consumer); }
            }
            @Override protected void done() {
                if (expected != revision) { return; }
                worker = null;
                try {
                    WorkspacePreview.Result result = get();
                    relationModel.setRows(result.relations());
                    relationStatus.setText(result.status() + "  ·  Double-click or Enter to navigate");
                }
                catch (CancellationException ignored) { }
                catch (Exception error) { relationModel.setRows(List.of()); relationStatus.setText("References unavailable: " + error.getMessage()); }
            }
        };
        worker.execute();
    }

    private void updateControls() {
        if (back == null) { return; }
        var go = tool.getService(GoToService.class);
        var history = tool.getService(NavigationHistoryService.class);
        boolean active = latest != null && !latest.program().isClosed();
        back.setEnabled(history.hasPrevious(go.getDefaultNavigatable()));
        forward.setEnabled(history.hasNext(go.getDefaultNavigatable()));
        save.setEnabled(active); goTo.setEnabled(active); search.setEnabled(active);
        pin.setEnabled(active && latest.program().getFunctionManager().getFunctionContaining(latest.address()) != null);
        if (pinned != null && !tool.getWindowManager().containsProvider(pinned)) { pinned = null; }
        clearPin.setEnabled(pinned != null);
        if (active) {
            var function = latest.program().getFunctionManager().getFunctionContaining(latest.address());
            context.setText(latest.program().getName() + "  /  " + (function == null ? "Data" : function.getName()) +
                "  @ " + latest.address() + "  ·  Following navigation");
        }
        else { context.setText("Open or import a program to start"); }
        if (pinned != null && pinned.getLocation() != null && pinned.getProgram() != null) {
            var address = pinned.getLocation().getAddress();
            var function = pinned.getProgram().getFunctionManager().getFunctionContaining(address);
            referenceStatus.setText("Fixed: " + pinned.getProgram().getName() + " / " +
                (function == null ? address : function.getName()) + " @ " + address);
            referenceStatus.setForeground(WorkspaceTheme.ACCENT);
        }
        else { referenceStatus.setText("No fixed reference"); referenceStatus.setForeground(WorkspaceTheme.TEXT); }
        context.setToolTipText(context.getText());
        referenceStatus.setToolTipText(referenceStatus.getText());
    }

    @Override public void writeConfigState(SaveState state) { state.putString("WorkspacePreset", preset.name()); }
    @Override public void readConfigState(SaveState state) {
        try { preset = Preset.valueOf(state.getString("WorkspacePreset", "READ")); }
        catch (IllegalArgumentException ignored) { preset = Preset.READ; }
        changingPreset = true; presets.setSelectedItem(preset); changingPreset = false;
    }

    @Override protected void dispose() {
        started = false; revision++;
        if (observedProgram != null) { observedProgram.removeListener(this); observedProgram = null; }
        debounce.stop(); statusTimer.stop();
        if (monitor != null) { monitor.cancel(); }
        if (worker != null) { worker.cancel(true); }
        projectTree.dispose();
        for (PanelProvider panel : List.of(toolbar, project, relations, referenceHint, contextProvider)) { tool.removeComponentProvider(panel); }
        super.dispose();
    }

    private final class PanelProvider extends ComponentProviderAdapter {
        private final JComponent component;
        PanelProvider(String name, JComponent component, WindowPosition position) {
            super(WorkspaceShellPlugin.this.tool, name, WorkspaceShellPlugin.this.getName());
            this.component = component;
            setDefaultWindowPosition(position);
            setWindowGroup("Workspace");
            addToTool();
        }
        @Override public JComponent getComponent() { return component; }
    }

    private static final class RelationModel extends AbstractTableModel {
        private List<WorkspacePreview.Relation> rows = List.of();
        void setRows(List<WorkspacePreview.Relation> rows) { this.rows = rows; fireTableDataChanged(); }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public String getColumnName(int column) { return new String[]{"Relation", "Function / symbol", "Address"}[column]; }
        @Override public Object getValueAt(int row, int column) {
            WorkspacePreview.Relation item = rows.get(row);
            return switch (column) { case 0 -> item.kind(); case 1 -> item.label(); default -> item.target().address().toString(); };
        }
    }
}
