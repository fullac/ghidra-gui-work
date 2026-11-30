// 用途：在后台读取真实反编译与引用结果，不改写被分析程序。
package local.analysisworkspace;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.decompiler.ClangFuncNameToken;
import ghidra.app.decompiler.PrettyPrinter;
import ghidra.app.decompiler.component.DecompilerUtils;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.Symbol;
import ghidra.util.UndefinedFunction;
import ghidra.util.task.TaskMonitor;
import local.analysisworkspace.WorkspaceState.Target;

final class WorkspacePreview {
    static final int ROW_LIMIT = 300;
    static final int TEXT_LIMIT = 250_000;
    record Relation(String kind, String label, Target target) {}
    record Highlight(int offset, int length, int syntax, Symbol functionSymbol, boolean externalFunction) {}
    record Result(String title, String text, List<Relation> relations, String status, List<Highlight> highlights) {
        Result(String title, String text, List<Relation> relations, String status) {
            this(title, text, relations, status, List.of());
        }
    }

    static Result relations(Target target, TaskMonitor monitor) throws Exception {
        monitor.checkCancelled();
        Program program = target.program();
        Function function = program.getFunctionManager().getFunctionContaining(target.address());
        Address anchor = function == null ? target.address() : function.getEntryPoint();
        String title = program.getName() + " :: " +
            (function == null ? "Data" : function.getName()) + " @ " + target.address();
        List<Relation> rows = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        boolean truncated = false;
        for (Reference ref : program.getReferenceManager().getReferencesTo(anchor)) {
            monitor.checkCancelled();
            if (rows.size() >= ROW_LIMIT) { truncated = true; break; }
            add(rows, seen, "Referenced by", program, ref.getFromAddress());
        }
        if (function != null) {
            for (Instruction instruction : program.getListing().getInstructions(function.getBody(), true)) {
                monitor.checkCancelled();
                if (rows.size() >= ROW_LIMIT) { truncated = true; break; }
                for (Reference ref : instruction.getReferencesFrom()) {
                    if (rows.size() >= ROW_LIMIT) { truncated = true; break; }
                    if (ref.getReferenceType().isCall()) {
                        add(rows, seen, "Calls", program, ref.getToAddress());
                    }
                }
            }
        }
        String status = rows.size() + " references" + (truncated ? " (limited to 300; use native references for more)" : "");
        return new Result(title, "", List.copyOf(rows), status);
    }

    static Result load(Target target, TaskMonitor monitor) throws Exception {
        Result relationResult = relations(target, monitor);
        Program program = target.program();
        Function function = program.getFunctionManager().getFunctionContaining(target.address());
        String title = relationResult.title();
        List<Relation> rows = relationResult.relations();
        String status = relationResult.status();
        if (function == null) {
            return new Result(title,
                "No function contains this address.\n\nUse the references table to locate code that uses this data,\n" +
                "or choose Open in > Listing to inspect it in the native view.", List.copyOf(rows), status);
        }
        DecompInterface decompiler = new DecompInterface();
        try {
            DecompileOptions options = new DecompileOptions();
            options.grabFromProgram(program);
            decompiler.setOptions(options);
            if (!decompiler.openProgram(program)) {
                return new Result(title, "Decompiler unavailable:\n" + decompiler.getLastMessage(),
                    List.copyOf(rows), "Decompiler unavailable; references remain usable");
            }
            monitor.checkCancelled();
            DecompileResults results = decompiler.decompileFunction(function, 15, monitor);
            monitor.checkCancelled();
            if (!results.decompileCompleted() || results.getDecompiledFunction() == null) {
                return new Result(title, "Decompilation did not complete:\n" + results.getErrorMessage(),
                    List.copyOf(rows), "Decompilation failed or timed out; references remain usable");
            }
            // 与原生 Decompiler 一样从带语义的词元生成行，避免正则猜测变量、字符串和函数名。
            StringBuilder code = new StringBuilder();
            List<Highlight> highlights = new ArrayList<>();
            boolean codeTruncated = false;
            var printer = new PrettyPrinter(function, results.getCCodeMarkup(), null);
            lines: for (var line : printer.getLines()) {
                monitor.checkCancelled();
                String indent = line.getIndentString();
                if (code.length() + indent.length() > TEXT_LIMIT) { codeTruncated = true; break; }
                code.append(indent);
                for (var token : line.getAllTokens()) {
                    monitor.checkCancelled();
                    String text = token.getText();
                    int offset = code.length();
                    if (offset + text.length() > TEXT_LIMIT) { codeTruncated = true; break lines; }
                    code.append(text);
                    Symbol symbol = null;
                    boolean external = false;
                    if (token instanceof ClangFuncNameToken name) {
                        Function called = DecompilerUtils.getFunction(program, name);
                        if (called != null && !(called instanceof UndefinedFunction)) {
                            symbol = called.getSymbol();
                            Function thunk = called.isThunk() ? called.getThunkedFunction(true) : null;
                            external = called.isExternal() || (thunk != null && thunk.isExternal());
                        }
                    }
                    if (!text.isEmpty()) {
                        highlights.add(new Highlight(offset, text.length(), token.getSyntaxType(), symbol, external));
                    }
                }
                if (code.length() >= TEXT_LIMIT) { codeTruncated = true; break; }
                code.append('\n');
            }
            if (codeTruncated) {
                code.append("\n\n[Preview truncated; open the native Decompiler for full output]");
            }
            return new Result(title, code.toString(), List.copyOf(rows), status, List.copyOf(highlights));
        }
        finally { decompiler.dispose(); }
    }

    private static void add(List<Relation> rows, Set<String> seen, String kind, Program program, Address address) {
        if (!seen.add(kind + ":" + address)) { return; }
        Function function = program.getFunctionManager().getFunctionContaining(address);
        var symbol = program.getSymbolTable().getPrimarySymbol(address);
        String name = function != null ? function.getName() : symbol != null ? symbol.getName() : address.toString();
        rows.add(new Relation(kind, name, new Target(program, address)));
    }
}
