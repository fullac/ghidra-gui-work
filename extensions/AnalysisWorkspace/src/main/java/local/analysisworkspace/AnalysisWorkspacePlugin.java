// 用途：注册可选原生工作区并转发程序生命周期事件，不替换现有界面。
package local.analysisworkspace;

import javax.swing.SwingUtilities;

import ghidra.app.plugin.ProgramPlugin;
import ghidra.app.services.GoToService;
import ghidra.framework.options.SaveState;
import ghidra.framework.plugintool.PluginInfo;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.PluginStatus;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;

@PluginInfo(status = PluginStatus.STABLE, packageName = ghidra.app.CorePluginPackage.NAME, category = "Navigation",
    shortDescription = "Optional reading and tracing workspace",
    description = "Adds a native workspace with local presets, explicit follow/fixed state and unified navigation; existing providers are not rearranged.",
    servicesRequired = { GoToService.class })
public class AnalysisWorkspacePlugin extends ProgramPlugin {
    private final AnalysisWorkspaceProvider provider;

    public AnalysisWorkspacePlugin(PluginTool tool) {
        super(tool);
        provider = new AnalysisWorkspaceProvider(tool, getName());
    }

    public AnalysisWorkspaceProvider getWorkspaceProvider() { return provider; }

    @Override protected void programActivated(Program program) {
        onEdt(() -> provider.see(program == null ? null : new ProgramLocation(program, program.getMinAddress())));
    }

    @Override protected void locationChanged(ProgramLocation location) {
        onEdt(() -> provider.see(location));
    }

    @Override protected void programClosed(Program program) {
        onEdt(() -> provider.programClosed(program));
    }

    @Override public void writeConfigState(SaveState state) {
        state.putString("AnalysisWorkspace.Preset", provider.getPreset().name());
    }

    @Override public void readConfigState(SaveState state) {
        String preset = state.getString("AnalysisWorkspace.Preset", "READ");
        onEdt(() -> {
            try { provider.restorePreset(WorkspaceState.Preset.valueOf(preset)); }
            catch (IllegalArgumentException ignored) { provider.restorePreset(WorkspaceState.Preset.READ); }
        });
    }

    @Override protected void dispose() {
        provider.dispose();
        super.dispose();
    }

    private void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) { action.run(); }
        else { SwingUtilities.invokeLater(() -> { if (!isDisposed()) { action.run(); } }); }
    }
}
