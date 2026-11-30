// 用途：提供独立工作区的正式启动和项目选择入口，复用 Ghidra 项目锁与数据格式。
package local.analysisworkspace;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.*;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;

import ghidra.GhidraApplicationLayout;
import ghidra.framework.Application;
import ghidra.framework.GhidraApplicationConfiguration;
import ghidra.framework.main.FrontEndTool;
import ghidra.framework.model.Project;
import ghidra.framework.model.ProjectLocator;
import ghidra.framework.project.DefaultProjectManager;
import ghidra.util.Msg;

public final class WorkspaceApplication {
    static final class Projects extends DefaultProjectManager {}
    private final Projects projects = new Projects();
    private final Path profile;
    private FrontEndTool backend;
    private WorkspaceTool tool;

    WorkspaceApplication(Path profile) { this.profile = profile; }

    static FrontEndTool createBackend(Projects projects, Project project, Runnable exit) throws Exception {
        // 每个项目独立持有原生服务宿主，复用恢复快照和插件选项服务，宿主不显示窗口。
        var backend = new FrontEndTool(projects) {
            @Override public void close() { exit.run(); }
            @Override protected void shutdown() { /* 进程由工作区主窗口管理。 */ }
        };
        var manager = project.getToolManager();
        if (manager.getActiveWorkspace() == null) { manager.createWorkspace("Workspace").setActive(); }
        backend.setActiveProject(project);
        return backend;
    }

    public static void main(String[] args) {
        try {
            if (args.length != 1 && !(args.length == 3 && args[1].equals("--project"))) {
                throw new IllegalArgumentException("Usage: WorkspaceApplication <Ghidra directory> [--project project.gpr]");
            }
            var config = new GhidraApplicationConfiguration();
            config.setShowSplashScreen(false);
            Application.initializeApplication(new GhidraApplicationLayout(new File(args[0])), config);
            SwingUtilities.invokeLater(() -> {
                WorkspaceTheme.install();
                var app = new WorkspaceApplication(Path.of(System.getProperty("workspace.profile")));
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
                    Desktop.getDesktop().setQuitHandler((event, response) -> {
                        if (app.tool == null || app.tool.requestClose()) { response.performQuit(); }
                        else { response.cancelQuit(); }
                    });
                }
                if (args.length == 3) { app.open(Path.of(args[2]), false); }
                else { app.chooseProject(); }
            });
        }
        catch (Exception error) {
            System.err.println(error.getMessage());
            System.exit(1);
        }
    }

    void chooseProject() {
        Object[] options = {"Open project", "New project", "Cancel"};
        int choice = JOptionPane.showOptionDialog(tool == null ? null : tool.getToolFrame(),
            "Open an existing Ghidra project or create a local project.", "Ghidra Workspace",
            JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (choice != 0 && choice != 1) {
            if (tool == null) { System.exit(0); }
            return;
        }
        var chooser = new JFileChooser();
        chooser.setDialogTitle(choice == 0 ? "Open Ghidra Project" : "Create Ghidra Project");
        chooser.setFileFilter(new FileNameExtensionFilter("Ghidra project (*.gpr)", "gpr"));
        int result = choice == 0 ? chooser.showOpenDialog(tool == null ? null : tool.getToolFrame())
            : chooser.showSaveDialog(tool == null ? null : tool.getToolFrame());
        if (result != JFileChooser.APPROVE_OPTION) {
            if (tool == null) { chooseProject(); }
            return;
        }
        Path path = chooser.getSelectedFile().toPath().toAbsolutePath();
        if (choice == 1 && !path.toString().endsWith(".gpr")) { path = Path.of(path + ".gpr"); }
        open(path, choice == 1);
    }

    void open(Path path, boolean create) {
        Project opened = null;
        try {
            var locator = locator(path);
            if (!create && !locator.getMarkerFile().isFile()) {
                throw new IllegalArgumentException("Project file does not exist: " + path);
            }
            if (create && (locator.getMarkerFile().exists() || locator.getProjectDir().exists())) {
                throw new IllegalArgumentException("A project already exists at this location.");
            }
            if (tool != null && !tool.requestClose()) { return; }
            tool = null;
            opened = create ? projects.createProject(locator, null, true) : projects.openProject(locator, false, false);
            backend = createBackend(projects, opened, () -> {
                if (tool == null || tool.requestClose()) { System.exit(0); }
            });
            tool = new WorkspaceTool(opened, profile, this::chooseProject, () -> System.exit(0));
            tool.setVisible(true);
            tool.initializeWorkspace();
        }
        catch (Exception error) {
            if (opened != null && tool == null) {
                if (backend != null) { backend.dispose(); }
                opened.close();
            }
            Msg.showError(this, tool == null ? null : tool.getToolFrame(), "Unable to open project", error.getMessage(), error);
            if (tool == null) { SwingUtilities.invokeLater(this::chooseProject); }
        }
    }

    static ProjectLocator locator(Path path) {
        path = path.toAbsolutePath().normalize();
        String filename = path.getFileName().toString();
        if (!filename.endsWith(".gpr") || filename.length() <= 4) {
            throw new IllegalArgumentException("Choose a Ghidra .gpr project file.");
        }
        return new ProjectLocator(path.getParent().toString(), filename.substring(0, filename.length() - 4));
    }
}
