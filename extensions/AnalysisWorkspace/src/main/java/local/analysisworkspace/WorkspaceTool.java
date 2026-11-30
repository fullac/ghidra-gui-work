// 用途：承载原生 CodeBrowser 插件、独立工具配置和安全关闭流程。
package local.analysisworkspace;

import java.awt.*;
import java.io.*;
import java.nio.file.*;
import javax.swing.SwingUtilities;

import org.jdom2.Document;
import org.jdom2.output.Format;
import org.jdom2.output.XMLOutputter;

import docking.ComponentProvider;
import docking.action.DockingAction;
import docking.action.MenuData;
import ghidra.framework.ToolUtils;
import ghidra.framework.main.AppInfo;
import ghidra.framework.model.Project;
import ghidra.framework.project.tool.GhidraTool;
import ghidra.framework.project.tool.GhidraToolTemplate;
import ghidra.util.Msg;

final class WorkspaceTool extends GhidraTool {
    private final Path profile;
    private final Runnable chooseProject;
    private final Runnable onExit;
    private WorkspaceShellPlugin shell;
    private boolean closed;
    private boolean ready;
    private boolean dockingQueued;
    private final boolean restored;

    WorkspaceTool(Project project, Path profile, Runnable chooseProject, Runnable onExit) throws Exception {
        super(project, template(profile));
        this.profile = profile;
        this.chooseProject = chooseProject;
        this.onExit = onExit;
        restored = getManagedPlugins().stream().anyMatch(p -> p instanceof WorkspaceShellPlugin);
        if (!restored) {
            addPlugin(WorkspaceShellPlugin.class.getName());
        }
        shell = (WorkspaceShellPlugin) getManagedPlugins().stream()
            .filter(p -> p instanceof WorkspaceShellPlugin).findFirst().orElseThrow();
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        if (!restored) {
            setSize(Math.min(1480, screen.width - 40), Math.min(920, screen.height - 50));
            getToolFrame().setLocation(screen.x + 20, screen.y + 25);
        }
        // 菜单和快捷键仍由原插件维护，主工具栏由工作区统一呈现。
        getWindowManager().getGlobalActions().forEach(action -> {
            if (action instanceof DockingAction dockingAction) { dockingAction.setToolBarData(null); }
        });
    }

    private static GhidraToolTemplate template(Path profile) {
        var saved = Files.isRegularFile(profile.resolve("workspace.tool")) ?
            ToolUtils.readToolTemplate(profile.resolve("workspace.tool").toFile()) : null;
        if (saved != null) { return (GhidraToolTemplate) saved; }
        var original = ToolUtils.getDefaultApplicationTools().stream()
            .filter(t -> t.getName().equals("CodeBrowser")).findFirst()
            .orElseThrow(() -> new IllegalStateException("Ghidra CodeBrowser template is unavailable"));
        var result = new GhidraToolTemplate(original.saveToXml(), null);
        result.setName("Ghidra Workspace");
        return result;
    }

    void initializeWorkspace() {
        ready = true;
        shell.start(restored);
    }

    WorkspaceShellPlugin shell() { return shell; }
    void chooseProject() { chooseProject.run(); }

    @Override protected void addExitAction() {
        DockingAction exit = new DockingAction("Exit Workspace", "Workspace") {
            @Override public void actionPerformed(docking.ActionContext context) { close(); }
        };
        exit.setMenuBarData(new MenuData(new String[]{"File", "Exit Workspace"}, null, "Window_Z"));
        addAction(exit);
    }

    @Override public void addComponentProvider(ComponentProvider provider, boolean show) {
        super.addComponentProvider(provider, show);
        dockNewPanels();
    }

    @Override public void showComponentProvider(ComponentProvider provider, boolean visible) {
        super.showComponentProvider(provider, visible);
        if (visible) { dockNewPanels(); }
    }

    private void dockNewPanels() {
        if (!ready || shell == null || dockingQueued || closed) { return; }
        dockingQueued = true;
        SwingUtilities.invokeLater(() -> {
            dockingQueued = false;
            if (!closed) { shell.dockNewPanels(); }
        });
    }

    @Override public void saveTool() {
        try { writeConfiguration(); setConfigChanged(false); }
        catch (IOException error) { Msg.showError(this, getToolFrame(), "Save layout failed", error.getMessage(), error); }
    }

    @Override protected boolean doSaveTool() {
        try { writeConfiguration(); return true; }
        catch (IOException error) {
            Msg.showError(this, getToolFrame(), "Save workspace failed", error.getMessage(), error);
            return false;
        }
    }

    void writeConfiguration() throws IOException {
        Files.createDirectories(profile);
        var xml = getToolTemplate(true).saveToXml();
        WorkspaceLayout.removeSessionReferences(xml, shell.referenceHint());
        Path pending = profile.resolve("workspace.tool.tmp");
        try (OutputStream out = Files.newOutputStream(pending)) {
            new XMLOutputter(Format.getPrettyFormat()).output(new Document(xml), out);
        }
        Files.move(pending, profile.resolve("workspace.tool"), StandardCopyOption.REPLACE_EXISTING);
    }

    boolean requestClose() {
        if (closed) { return true; }
        if (!canClose()) { return false; }
        closed = true;
        ready = false;
        Project project = getProject();
        dispose();
        var backend = AppInfo.getFrontEndTool();
        // 释放项目级服务；不调用 Project.save()，保留项目原有的工具会话配置。
        backend.dispose();
        project.close();
        return true;
    }

    @Override public void close() {
        if (requestClose()) { onExit.run(); }
    }
}
