// 用途：按 Ghidra 反编译词元显示原生语法配色与字体，保留只读选择和复制。
package local.analysisworkspace;

import java.awt.Color;
import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

import generic.theme.GColor;
import generic.theme.Gui;
import ghidra.app.decompiler.ClangToken;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.util.SymbolInspector;
import ghidra.framework.plugintool.PluginTool;
import local.analysisworkspace.WorkspacePreview.Highlight;
import local.analysisworkspace.WorkspacePreview.Result;

final class CodePreviewPane extends JTextPane {
    private final DecompileOptions colors = new DecompileOptions();
    private final SymbolInspector symbols;
    private final Color externalFunction = new GColor("color.fg.decompiler.external.function");

    CodePreviewPane(PluginTool tool) {
        symbols = new SymbolInspector(tool, this);
        setEditable(false);
        putClientProperty(HONOR_DISPLAY_PROPERTIES, true);
        Gui.registerFont(this, DecompileOptions.DEFAULT_FONT_ID);
        setForeground(colors.getDefaultColor());
        setBackground(colors.getBackgroundColor());
    }

    void showResult(Result result) {
        DefaultStyledDocument document = new DefaultStyledDocument();
        try {
            document.insertString(0, result.text(), attributes(colors.getDefaultColor()));
            for (Highlight highlight : result.highlights()) {
                document.setCharacterAttributes(highlight.offset(), highlight.length(),
                    attributes(colorFor(highlight)), false);
            }
        }
        catch (BadLocationException e) { throw new IllegalStateException("Invalid preview text range", e); }
        setStyledDocument(document);
        setCaretPosition(0);
        // 文档只保留颜色，不让样式检查器额外持有被分析程序。
        symbols.setProgram(null);
    }

    void showMessage(String message) {
        showResult(new Result("", message, java.util.List.of(), ""));
    }

    private Color colorFor(Highlight highlight) {
        if (highlight.syntax() == ClangToken.FUNCTION_COLOR) {
            if (highlight.functionSymbol() == null) { return colors.getErrorColor(); }
            if (highlight.externalFunction()) { return externalFunction; }
            symbols.setProgram(highlight.functionSymbol().getProgram());
            return symbols.getColor(highlight.functionSymbol());
        }
        return switch (highlight.syntax()) {
            case ClangToken.KEYWORD_COLOR -> colors.getKeywordColor();
            case ClangToken.TYPE_COLOR -> colors.getTypeColor();
            case ClangToken.COMMENT_COLOR -> colors.getCommentColor();
            case ClangToken.VARIABLE_COLOR -> colors.getVariableColor();
            case ClangToken.CONST_COLOR -> colors.getConstantColor();
            case ClangToken.PARAMETER_COLOR -> colors.getParameterColor();
            case ClangToken.GLOBAL_COLOR -> colors.getGlobalColor();
            case ClangToken.ERROR_COLOR -> colors.getErrorColor();
            case ClangToken.SPECIAL_COLOR -> colors.getSpecialColor();
            default -> colors.getDefaultColor();
        };
    }

    private static SimpleAttributeSet attributes(Color color) {
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setForeground(attributes, color);
        return attributes;
    }

    @Override public boolean getScrollableTracksViewportWidth() {
        return getParent() == null || getUI().getPreferredSize(this).width <= getParent().getWidth();
    }

    void dispose() { symbols.dispose(); }
}
