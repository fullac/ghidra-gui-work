// 用途：通过原生停靠布局数据组织整窗预设，保留组件、菜单和导航上下文。
package local.analysisworkspace;

import java.awt.Rectangle;
import java.util.*;
import org.jdom2.Element;
import docking.ComponentProvider;
import local.analysisworkspace.WorkspaceState.Preset;

final class WorkspaceLayout {
    private final WorkspaceTool tool;
    private final WorkspaceShellPlugin shell;
    private final Set<Long> knownProviders = new HashSet<>();
    private final List<ComponentProvider> hiddenSide = new ArrayList<>();
    private final List<ComponentProvider> hiddenBottom = new ArrayList<>();

    WorkspaceLayout(WorkspaceTool tool, WorkspaceShellPlugin shell) { this.tool = tool; this.shell = shell; }

    void apply(Preset preset) {
        hiddenSide.clear(); hiddenBottom.clear();
        List<ComponentProvider> all = providers();
        Element side = node();
        Element left = node();
        Element right = node();
        Element bottom = node();
        Element header = node();
        Element footer = node();
        Set<String> enabled = Set.of("Workspace Toolbar", "Workspace Context", "Project", "Symbol Tree", "Functions Window",
            "DataTypes Provider", "Listing", "Decompiler", "Function Graph", "References / Calls");
        all.sort(Comparator.comparingInt(this::order));
        for (ComponentProvider p : all) {
            Element group;
            boolean active = enabled.contains(p.getName());
            if (p == shell.toolbarProvider()) { group = header; }
            else if (p == shell.contextProvider()) { group = footer; }
            else if (isSidebar(p)) { group = side; }
            else if (p == shell.referenceHint() || p == shell.pinned()) {
                group = right;
                active = preset == Preset.COMPARE &&
                    ((shell.pinned() == null && p == shell.referenceHint()) || p == shell.pinned());
            }
            else if (p.getName().equals("Decompiler") && p != shell.pinned()) {
                group = preset == Preset.COMPARE ? left : right;
            }
            else if (Set.of("Listing", "Function Graph", "Bytes").contains(p.getName())) { group = left; }
            else { group = bottom; }
            group.addContent(info(p, active));
        }
        select(side, "Project", null);
        select(left, preset == Preset.TRACE ? "Function Graph" : preset == Preset.COMPARE ? "Decompiler" : "Listing", null);
        select(right, preset == Preset.COMPARE ? (shell.pinned() == null ? "Fixed Reference" : "Decompiler") : "Decompiler",
            preset == Preset.COMPARE && shell.pinned() != null ? shell.pinned().getInstanceID() : null);
        select(bottom, "References / Calls", null);

        Rectangle bounds = tool.getToolFrame().getBounds();
        int w = Math.max(900, bounds.width - 20), h = Math.max(600, bounds.height - 90);
        int sideWidth = Math.min(220, w / 5);
        int bodyHeight = h - 46 - 26;
        int bottomHeight = Math.min(190, bodyHeight / 4);
        Element editors = split("HORIZONTAL", w - sideWidth, bodyHeight - bottomHeight, (w - sideWidth) / 2, left, right);
        Element body = split("VERTICAL", w - sideWidth, bodyHeight, bodyHeight - bottomHeight, editors, bottom);
        Element content = split("HORIZONTAL", w, bodyHeight, sideWidth, side, body);
        Element root = tool.saveWindowingDataToXml();
        root.removeContent();
        Element main = split("VERTICAL", w, h - 26, 46, header, content);
        root.addContent(split("VERTICAL", w, h, h - 26, main, footer));
        ComponentProvider focus = all.stream().filter(p -> p.getName().equals(
            preset == Preset.TRACE ? "Function Graph" : preset == Preset.COMPARE ? "Decompiler" : "Listing") && p != shell.pinned())
            .findFirst().orElseThrow();
        root.setAttribute("FOCUSED_OWNER", focus.getOwner());
        root.setAttribute("FOCUSED_NAME", focus.getName());
        root.setAttribute("FOCUSED_TITLE", focus.getTitle());
        // 原生停靠管理器在窗口尚未获得焦点时使用默认组件，必须与当前布局一致。
        tool.setDefaultComponent(focus);
        restore(root);
        tool.showComponentProvider(focus, true);
        rememberProviders();
    }

    void rememberProviders() { providers().forEach(p -> knownProviders.add(p.getInstanceID())); }

    // 原生搜索结果和脚本等动态面板只在首次出现时归入主窗，用户后续拖动不被干预。
    void dockNewPanels() {
        List<ComponentProvider> added = providers().stream().filter(p -> !knownProviders.contains(p.getInstanceID())).toList();
        if (added.isEmpty()) { return; }
        Element root = tool.saveWindowingDataToXml();
        Element destination = findNode(root, "References / Calls");
        if (destination == null) { return; }
        for (ComponentProvider p : added) {
            removeInfo(root, p.getInstanceID());
            destination.addContent(info(p, p.isVisible()));
            if (p.isVisible()) { destination.setAttribute("TOP_INFO", Integer.toString(destination.getChildren().size() - 1)); }
            knownProviders.add(p.getInstanceID());
        }
        restore(root);
    }

    void toggleSidebar() { toggle(hiddenSide, providers().stream().filter(this::isSidebar).toList()); }
    void toggleBottom() {
        Element root = tool.saveWindowingDataToXml();
        Element group = findNode(root, "References / Calls");
        if (group == null) { return; }
        Set<Long> ids = new HashSet<>();
        for (Object value : group.getChildren("COMPONENT_INFO")) {
            ids.add(Long.parseLong(((Element) value).getAttributeValue("INSTANCE_ID")));
        }
        toggle(hiddenBottom, providers().stream().filter(p -> ids.contains(p.getInstanceID())).toList());
    }

    private void toggle(List<ComponentProvider> hidden, List<ComponentProvider> candidates) {
        if (!hidden.isEmpty()) {
            List<ComponentProvider> restore = List.copyOf(hidden); hidden.clear();
            restore.forEach(p -> tool.showComponentProvider(p, true));
        }
        else {
            hidden.addAll(candidates.stream().filter(ComponentProvider::isVisible).toList());
            hidden.forEach(p -> tool.showComponentProvider(p, false));
        }
    }

    private boolean isSidebar(ComponentProvider p) {
        return Set.of("Project", "Symbol Tree", "Functions Window", "DataTypes Provider", "Program Tree").contains(p.getName());
    }

    private int order(ComponentProvider p) {
        List<String> order = List.of("Workspace Toolbar", "Project", "Symbol Tree", "Functions Window", "DataTypes Provider",
            "Listing", "Function Graph", "Decompiler", "Fixed Reference", "References / Calls");
        int index = order.indexOf(p.getName());
        return index < 0 ? 100 : index;
    }

    private List<ComponentProvider> providers() {
        return new ArrayList<>(tool.getWindowManager().getComponentProviders(ComponentProvider.class));
    }

    private void restore(Element root) {
        tool.restoreWindowingDataFromXml(new Element("TOOL").addContent(root));
        tool.getWindowManager().showComponentHeader(shell.toolbarProvider(), false);
        tool.getWindowManager().showComponentHeader(shell.contextProvider(), false);
    }

    private static Element node() { return new Element("COMPONENT_NODE").setAttribute("TOP_INFO", "0"); }

    static Element info(ComponentProvider p, boolean active) {
        return new Element("COMPONENT_INFO").setAttribute("NAME", p.getName()).setAttribute("OWNER", p.getOwner())
            .setAttribute("TITLE", p.getTitle()).setAttribute("GROUP", p.getWindowGroup())
            .setAttribute("ACTIVE", Boolean.toString(active)).setAttribute("INSTANCE_ID", Long.toString(p.getInstanceID()));
    }

    private static Element split(String direction, int width, int height, int divider, Element a, Element b) {
        // Ghidra 的布局格式使用千分比，而不是像素。
        int ratio = Math.round(1000f * divider / (direction.equals("HORIZONTAL") ? width : height));
        return new Element("SPLIT_NODE").setAttribute("WIDTH", "" + width).setAttribute("HEIGHT", "" + height)
            .setAttribute("ORIENTATION", direction).setAttribute("DIVIDER_LOCATION", "" + ratio).addContent(a).addContent(b);
    }

    private static void select(Element node, String name, Long id) {
        List<?> children = node.getChildren();
        for (int i = 0; i < children.size(); i++) {
            Element item = (Element) children.get(i);
            if (name.equals(item.getAttributeValue("NAME")) && (id == null || id.toString().equals(item.getAttributeValue("INSTANCE_ID")))) {
                node.setAttribute("TOP_INFO", Integer.toString(i)); return;
            }
        }
    }

    private static Element findNode(Element root, String name) {
        if (root.getName().equals("COMPONENT_NODE")) {
            for (Object value : root.getChildren("COMPONENT_INFO")) {
                if (name.equals(((Element) value).getAttributeValue("NAME"))) { return root; }
            }
        }
        for (Object child : root.getChildren()) {
            Element found = findNode((Element) child, name);
            if (found != null) { return found; }
        }
        return null;
    }

    private static void removeInfo(Element root, long id) {
        for (Object value : new ArrayList<>(root.getChildren())) {
            Element child = (Element) value;
            if (Long.toString(id).equals(child.getAttributeValue("INSTANCE_ID"))) { root.removeContent(child); }
            else { removeInfo(child, id); }
        }
    }

    static void removeSessionReferences(Element root, ComponentProvider hint) {
        Element selected = null;
        if (root.getName().equals("COMPONENT_NODE") && !root.getChildren().isEmpty()) {
            int top = Integer.parseInt(root.getAttributeValue("TOP_INFO", "0"));
            selected = root.getChildren().get(Math.min(top, root.getChildren().size() - 1));
        }
        for (Object value : new ArrayList<>(root.getChildren())) {
            Element child = (Element) value;
            if (child.getName().equals("COMPONENT_INFO") && "DecompilePlugin".equals(child.getAttributeValue("OWNER")) &&
                    "disconnected".equals(child.getAttributeValue("GROUP"))) {
                root.removeContent(child);
                if (hint != null && child == selected) {
                    Element existing = root.getChildren().stream().filter(e ->
                        hint.getName().equals(e.getAttributeValue("NAME"))).findFirst().orElse(null);
                    if (existing == null) { existing = info(hint, true); root.addContent(existing); }
                    existing.setAttribute("ACTIVE", "true");
                    selected = existing;
                }
            }
            else { removeSessionReferences(child, hint); }
        }
        if (selected != null) {
            root.setAttribute("TOP_INFO", Integer.toString(Math.max(0, root.getChildren().indexOf(selected))));
        }
    }
}
