// 用途：管理工作区跟随、固定与对比位置，隔离不同程序的同地址数据。
package local.analysisworkspace;

import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Program;

final class WorkspaceState {
    enum Preset {
        READ("Read"), TRACE("Trace"), COMPARE("Compare");
        private final String label;
        Preset(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    record Target(Program program, Address address) {
        Target {
            if (program == null || address == null) {
                throw new IllegalArgumentException("A target needs a program and address");
            }
        }
        boolean belongsTo(Program other) { return program == other; }
    }

    private Target latest;
    private Target displayed;
    private Target pinned;
    private boolean following = true;
    private Preset preset = Preset.READ;

    void see(Target target) {
        latest = target;
        if (following) { displayed = target; }
    }

    void follow(boolean enabled) {
        following = enabled || displayed == null;
        if (following) { displayed = latest; }
    }

    void pin() { pinned = displayed; }
    void clearPin() { pinned = null; }
    void preset(Preset value) { preset = value; }
    Preset preset() { return preset; }
    boolean following() { return following; }
    Target displayed() { return displayed; }
    Target pinned() { return pinned; }

    void closed(Program program) {
        if (latest != null && latest.belongsTo(program)) { latest = null; }
        if (pinned != null && pinned.belongsTo(program)) { pinned = null; }
        if (displayed != null && displayed.belongsTo(program)) {
            following = true;
            displayed = latest;
        }
    }
}
