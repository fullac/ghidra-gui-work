// 用途：提供原生样式的独立阅读、追踪和固定对比面板，只读展示并复用已有导航。
package local.analysisworkspace;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;

import docking.ComponentProvider;
import docking.WindowPosition;
import docking.widgets.label.GLabel;
import docking.widgets.table.GTable;
import ghidra.app.services.GoToService;
import ghidra.app.nav.Navigatable;
import ghidra.framework.plugintool.ComponentProviderAdapter;
import ghidra.framework.plugintool.PluginTool;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.HelpLocation;
import ghidra.util.task.TaskMonitorAdapter;
import local.analysisworkspace.WorkspacePreview.Relation;
import local.analysisworkspace.WorkspacePreview.Result;
import local.analysisworkspace.WorkspaceState.Preset;
import local.analysisworkspace.WorkspaceState.Target;

public final class AnalysisWorkspaceProvider extends ComponentProviderAdapter {
    enum NativeView {
        LISTING("Listing", "Listing"), DECOMPILER("Decompiler", "Decompiler"),
        GRAPH("Function Graph", "Function Graph");
        final String title;
        final String providerName;
        NativeView(String title, String providerName) { this.title = title; this.providerName = providerName; }
        @Override public String toString() { return title; }
    }

    private final WorkspaceState state = new WorkspaceState();
    private final JPanel panel = new JPanel(new BorderLayout(0, 6));
    private final JPanel content = new JPanel(new BorderLayout());
    private final JComboBox<Preset> presets = new JComboBox<>(Preset.values());
    private final JToggleButton follow = new JToggleButton("Following", true);
    private final JButton pin = new JButton("Pin for comparison");
    private final JButton clearPin = new JButton("Clear pin");
    private final JButton refresh = new JButton("Refresh");
    private final JComboBox<NativeView> nativeViews = new JComboBox<>(NativeView.values());
    private final JButton open = new JButton("Open");
    private final JLabel context = new JLabel("Open a program and select a location in the native Listing.");
    private final JLabel status = new JLabel("Ready");
    private final JLabel actionTarget = new JLabel("Navigation target: current location");
    private final CodePane primary = new CodePane("Current location");
    private final CodePane reference = new CodePane("Pinned reference");
    private final RelationsModel relations = new RelationsModel();
    private final GTable table = new GTable(relations);
    private final JPanel relationPanel = new JPanel(new BorderLayout(0, 4));
    private final Timer debounce;
    private PreviewWorker worker;
    private long generation;
    private boolean disposed;
    private boolean busy;
    private boolean restoringPreset;

    AnalysisWorkspaceProvider(PluginTool tool, String owner) {
        super(tool, "Analysis Workspace", owner);
        setTitle("Analysis Workspace");
        setHelpLocation(new HelpLocation("AnalysisWorkspace", "Overview"));
        // 新窗口默认浮动；预设只重排自身内容，不改原工具的停靠布局。
        setDefaultWindowPosition(WindowPosition.WINDOW);
        setWindowGroup("AnalysisWorkspace");
        debounce = new Timer(180, e -> startPreview());
        debounce.setRepeats(false);
        buildUi();
        updateControls();
        addToTool();
    }

    private void buildUi() {
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        panel.setPreferredSize(new Dimension(1080, 650));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        controls.add(new GLabel("Workspace:"));
        controls.add(presets);
        controls.add(follow);
        controls.add(pin);
        controls.add(clearPin);
        controls.add(refresh);
        JPanel navigation = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        navigation.add(new GLabel("Open in:"));
        navigation.add(nativeViews);
        navigation.add(open);
        navigation.add(actionTarget);
        JPanel header = new JPanel(new java.awt.GridLayout(3, 1, 0, 5));
        header.add(controls);
        header.add(navigation);
        header.add(context);
        panel.add(header, BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);
        panel.add(status, BorderLayout.SOUTH);
        presets.setName("workspace.preset");
        follow.setName("workspace.follow");
        pin.setName("workspace.pin");
        clearPin.setName("workspace.clearPin");
        open.setName("workspace.open");
        refresh.setName("workspace.refresh");
        follow.setToolTipText("Following tracks native navigation; Fixed keeps this preview at its current address.");
        pin.setToolTipText("Keep the current function as a reference while navigating elsewhere.");
        presets.setToolTipText("Changes only this optional workspace, never the original Ghidra layout.");
        refresh.setToolTipText("Reload names, types, references and pseudocode after analysis or edits.");
        primary.text.setComponentPopupMenu(popup(state::displayed));
        reference.text.setComponentPopupMenu(popup(state::pinned));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.setAutoLookupColumn(1);
        table.setAccessibleNamePrefix("Workspace references");
        table.setPreferenceKey("AnalysisWorkspace.References");
        table.getColumnModel().getColumn(0).setPreferredWidth(100);
        table.getColumnModel().getColumn(1).setPreferredWidth(170);
        table.getColumnModel().getColumn(2).setPreferredWidth(110);
        JLabel relationTitle = new GLabel("References / calls");
        relationTitle.setToolTipText("Double-click or press Enter to open the selected reference in Listing.");
        table.setToolTipText("Double-click or press Enter to navigate; right-click to choose a native view.");
        relationPanel.add(relationTitle, BorderLayout.NORTH);
        relationPanel.add(new JScrollPane(table), BorderLayout.CENTER);
        table.setComponentPopupMenu(popup(this::navigationTarget));
        table.getSelectionModel().addListSelectionListener(e -> updateNavigation());
        table.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { selectPopupRow(e); }
            @Override public void mouseReleased(MouseEvent e) { selectPopupRow(e); }
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                    openNative(NativeView.LISTING, navigationTarget());
                }
            }
            private void selectPopupRow(MouseEvent e) {
                if (!e.isPopupTrigger()) { return; }
                int row = table.rowAtPoint(e.getPoint());
                if (row >= 0) { table.setRowSelectionInterval(row, row); }
                else { table.clearSelection(); }
            }
        });
        table.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "workspace.open");
        table.getActionMap().put("workspace.open", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { openNative(NativeView.LISTING, navigationTarget()); }
        });
        presets.addActionListener(e -> applyPreset((Preset) presets.getSelectedItem()));
        follow.addActionListener(e -> setFollowing(follow.isSelected()));
        pin.addActionListener(e -> pinCurrent());
        clearPin.addActionListener(e -> clearReference());
        refresh.addActionListener(e -> queuePreview());
        nativeViews.addActionListener(e -> updateNavigation());
        open.addActionListener(e -> openNative((NativeView) nativeViews.getSelectedItem(), navigationTarget()));
        layoutPreset();
    }

    private JPopupMenu popup(Supplier<Target> target) {
        JPopupMenu menu = new JPopupMenu();
        for (NativeView view : NativeView.values()) {
            JMenuItem item = new JMenuItem("Open in " + view.title);
            item.addActionListener(e -> openNative(view, target.get()));
            menu.add(item);
        }
        menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                for (int i = 0; i < NativeView.values().length; i++) {
                    NativeView view = NativeView.values()[i];
                    JMenuItem item = (JMenuItem) menu.getComponent(i);
                    item.setEnabled(canOpen(view, target.get()));
                    item.setToolTipText(nativeProvider(view) == null ?
                        "Enable the native " + view.title + " plugin in File > Configure first." : null);
                }
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {}
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {}
        });
        return menu;
    }

    void see(ProgramLocation location) {
        if (disposed) { return; }
        Target previous = state.displayed();
        state.see(location == null || location.getProgram().isClosed() ? null :
            new Target(location.getProgram(), location.getAddress()));
        updateControls();
        if (!java.util.Objects.equals(previous, state.displayed())) { queuePreview(); }
    }

    void programClosed(Program program) {
        if (disposed) { return; }
        state.closed(program);
        updateControls();
        queuePreview();
    }

    void setFollowing(boolean enabled) {
        state.follow(enabled);
        updateControls();
        queuePreview();
    }

    void pinCurrent() {
        if (!valid(state.displayed())) { return; }
        state.pin();
        setPreset(Preset.COMPARE);
        updateControls();
        queuePreview();
    }

    void clearReference() {
        state.clearPin();
        updateControls();
        queuePreview();
    }

    Preset getPreset() { return state.preset(); }

    void setPreset(Preset preset) {
        if (presets.getSelectedItem() != preset) { presets.setSelectedItem(preset); }
        else { applyPreset(preset); }
    }

    void restorePreset(Preset preset) {
        restoringPreset = true;
        try { setPreset(preset); }
        finally { restoringPreset = false; }
    }

    private void applyPreset(Preset preset) {
        if (preset == null || disposed) { return; }
        if (!restoringPreset && state.preset() != preset) { tool.setConfigChanged(true); }
        state.preset(preset);
        layoutPreset();
        updateControls();
        queuePreview();
    }

    private void layoutPreset() {
        content.removeAll();
        JComponent left = state.preset() == Preset.TRACE ? relationPanel : primary.panel;
        JComponent right = switch (state.preset()) {
            case READ -> relationPanel;
            case TRACE -> primary.panel;
            case COMPARE -> reference.panel;
        };
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        double proportion = state.preset() == Preset.READ ? 0.62 : 0.5;
        split.setResizeWeight(proportion);
        split.setContinuousLayout(true);
        content.add(split, BorderLayout.CENTER);
        content.revalidate();
        content.repaint();
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (!disposed && split.getParent() == content) { split.setDividerLocation(proportion); }
        });
    }

    private void updateControls() {
        follow.setSelected(state.following());
        follow.setText(state.following() ? "Following" : "Fixed");
        follow.setEnabled(valid(state.displayed()));
        pin.setEnabled(valid(state.displayed()));
        clearPin.setEnabled(valid(state.pinned()));
        refresh.setEnabled(valid(state.displayed()));
        Target target = state.displayed();
        context.setText(target == null ? "Open a program and select a location in the native Listing." :
            "Program: " + target.program().getName() + "  |  Address: " + target.address() +
            "  |  " + (state.following() ? "Following native navigation" : "Fixed at this address"));
        context.setToolTipText(target == null ? null : target.program().getDomainFile().getPathname());
        updateNavigation();
    }

    private void updateNavigation() {
        NativeView view = (NativeView) nativeViews.getSelectedItem();
        Target target = navigationTarget();
        open.setEnabled(view != null && canOpen(view, target));
        open.setToolTipText(view != null && nativeProvider(view) == null ?
            "Enable the native " + view.title + " plugin in File > Configure first." : "Navigate using Ghidra's existing view.");
        actionTarget.setText("Target: " + (target == null ? "none" : target.program().getName() + " @ " + target.address()));
    }

    private Target navigationTarget() {
        int row = table.getSelectedRow();
        if (state.preset() != Preset.COMPARE && row >= 0) {
            int index = table.convertRowIndexToModel(row);
            if (index < relations.rows.size()) { return relations.rows.get(index).target(); }
        }
        return state.displayed();
    }

    private ComponentProvider nativeProvider(NativeView view) {
        for (ComponentProvider candidate : tool.getWindowManager().getComponentProviders(ComponentProvider.class)) {
            if (candidate.getName().equals(view.providerName) &&
                candidate instanceof Navigatable navigatable && navigatable.isConnected()) {
                return candidate;
            }
        }
        return null;
    }

    private boolean canOpen(NativeView view, Target target) {
        return valid(target) && tool.getService(GoToService.class) != null &&
            nativeProvider(view) != null;
    }

    boolean openNative(NativeView view, Target target) {
        if (!canOpen(view, target)) {
            status.setText("Navigation unavailable: select a location and enable the native " + view.title + " plugin.");
            return false;
        }
        GoToService goTo = tool.getService(GoToService.class);
        if (!goTo.goTo(new ProgramLocation(target.program(), target.address()))) {
            status.setText("Ghidra could not navigate to " + target.address());
            return false;
        }
        ComponentProvider destination = nativeProvider(view);
        tool.showComponentProvider(destination, true);
        if (!((Navigatable) destination).goTo(target.program(), new ProgramLocation(target.program(), target.address()))) {
            status.setText("The native " + view.title + " view could not display " + target.address());
            return false;
        }
        tool.toFront(destination);
        status.setText("Opened " + target.program().getName() + " @ " + target.address() + " in " + view.title);
        return true;
    }

    private static boolean valid(Target target) { return target != null && !target.program().isClosed(); }

    private void queuePreview() {
        cancelPreview();
        if (disposed) { return; }
        relations.setRows(List.of());
        updateControls();
        primary.clear(valid(state.displayed()) ? "Loading current location…" : "Select a function or data address in Ghidra.");
        reference.clear(valid(state.pinned()) ? "Loading pinned reference…" : "Use Pin for comparison to keep a reference here.");
        if (!valid(state.displayed())) { status.setText("No current location"); return; }
        if (!isVisible()) { status.setText("Preview paused while workspace is hidden"); return; }
        busy = true;
        status.setText("Loading preview…");
        debounce.restart();
    }

    private void startPreview() {
        if (disposed || !isVisible() || !valid(state.displayed())) { busy = false; return; }
        worker = new PreviewWorker(generation, state.displayed(), state.preset() == Preset.COMPARE ? state.pinned() : null);
        worker.execute();
    }

    private void cancelPreview() {
        generation++;
        debounce.stop();
        if (worker != null) {
            worker.monitor.cancel();
            worker.cancel(true);
            worker = null;
        }
        busy = false;
    }

    @Override public void componentShown() { queuePreview(); }
    @Override public void componentHidden() { cancelPreview(); }
    @Override public JComponent getComponent() { return panel; }

    void dispose() {
        disposed = true;
        cancelPreview();
        table.dispose();
        primary.text.dispose();
        reference.text.dispose();
        removeFromTool();
    }

    // 下列包内接口用于真实程序与插件的回归检查，不加入原工具的公共动作。
    WorkspaceState stateForTest() { return state; }
    boolean isBusy() { return busy; }
    String displayedText() { return primary.text.getText(); }
    String pinnedText() { return reference.text.getText(); }
    String statusText() { return status.getText(); }
    String contextText() { return context.getText(); }
    CodePreviewPane displayedCodeForTest() { return primary.text; }
    CodePreviewPane pinnedCodeForTest() { return reference.text; }
    List<Relation> relationRows() { return List.copyOf(relations.rows); }

    private final class PreviewWorker extends SwingWorker<List<Result>, Void> {
        private final long request;
        private final Target current;
        private final Target fixed;
        private final TaskMonitorAdapter monitor = new TaskMonitorAdapter(true);

        PreviewWorker(long request, Target current, Target fixed) {
            this.request = request;
            this.current = current;
            this.fixed = fixed;
        }

        @Override protected List<Result> doInBackground() throws Exception {
            List<Program> held = new ArrayList<>();
            try {
                for (Target target : fixed == null ? List.of(current) : List.of(current, fixed)) {
                    monitor.checkCancelled();
                    if (!held.contains(target.program())) {
                        if (!target.program().addConsumer(this)) { throw new CancellationException("Program closed"); }
                        held.add(target.program());
                    }
                }
                Result currentResult = WorkspacePreview.load(current, monitor);
                if (fixed == null) { return List.of(currentResult); }
                Result fixedResult = current.equals(fixed) ? currentResult : WorkspacePreview.load(fixed, monitor);
                return List.of(currentResult, fixedResult);
            }
            finally { held.forEach(program -> program.release(this)); }
        }

        @Override protected void done() {
            if (disposed || request != generation || isCancelled()) { return; }
            busy = false;
            worker = null;
            try {
                List<Result> results = get();
                Result main = results.get(0);
                primary.show(main);
                relations.setRows(main.relations());
                if (results.size() > 1) { reference.show(results.get(1)); }
                String pinStatus = results.size() > 1 ? " | Pinned: " + results.get(1).status() : "";
                status.setText(main.status() + pinStatus + " | Read-only preview; use native views to edit");
                updateControls();
            }
            catch (CancellationException ignored) { status.setText("Preview cancelled"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); status.setText("Preview interrupted"); }
            catch (ExecutionException e) {
                primary.clear("Could not load preview: " + e.getCause().getMessage());
                status.setText("Preview failed; native views remain available");
            }
        }
    }

    private final class CodePane {
        final JPanel panel = new JPanel(new BorderLayout(0, 4));
        final JLabel title = new JLabel();
        final CodePreviewPane text = new CodePreviewPane(tool);
        CodePane(String name) {
            title.setText(name + " — read-only preview");
            text.setEditable(false);
            text.setName("workspace." + name.replace(' ', '.'));
            panel.add(title, BorderLayout.NORTH);
            panel.add(new JScrollPane(text), BorderLayout.CENTER);
            panel.setMinimumSize(new Dimension(180, 150));
        }
        void clear(String message) { title.setText("Read-only preview"); text.showMessage(message); }
        void show(Result result) { title.setText(result.title()); title.setToolTipText(result.title()); text.showResult(result); }
    }

    private static final class RelationsModel extends AbstractTableModel {
        private List<Relation> rows = List.of();
        void setRows(List<Relation> value) { rows = value; fireTableDataChanged(); }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public String getColumnName(int column) { return new String[] { "Relation", "Function / symbol", "Address" }[column]; }
        @Override public Object getValueAt(int row, int column) {
            Relation value = rows.get(row);
            return switch (column) { case 0 -> value.kind(); case 1 -> value.label(); default -> value.target().address(); };
        }
    }
}
