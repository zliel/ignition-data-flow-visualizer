package com.zac.dataflowvisualizer.designer.ui;

import com.zac.dataflowvisualizer.common.model.GraphEdge;
import com.zac.dataflowvisualizer.common.model.GraphNode;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Left-to-right layered view of the Phase 1 data-flow graph.
 *
 * <p>Columns come from the longest path out of a root (nodes with no incoming edges), clamped to
 * five columns so degenerate input cannot push the graph off-screen. Everything is painted, so
 * {@link #getPreferredSize()} is what makes the panel scroll inside a {@link javax.swing.JScrollPane}.</p>
 *
 * <p>The selection listener receives the id of the clicked node, or {@code null} when the
 * selection is cleared by clicking empty space.</p>
 */
public final class FlowGraphPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final int NODE_W = 230, NODE_H = 92, COL_GAP = 150, ROW_GAP = 26, MARGIN = 32, CORNER = 14;
    private static final int MAX_COLUMN = 4; // columns 0..4, i.e. at most five columns

    private static final Color BACKGROUND = new Color(0xFAFBFC), TITLE = new Color(0x1F2937);
    private static final Color CAPTION = new Color(0x6B7280), HINT = new Color(0x8A94A6);
    private static final Color EDGE = new Color(0x9AA4B2), EDGE_LABEL = new Color(0x697382);
    private static final Color ACCENT = new Color(0x2F6FE0);

    private static final Palette SOURCE = new Palette(new Color(0xE3EBF7), new Color(0x8FA6C4));
    private static final Palette TAG = new Palette(new Color(0xE2F3E6), new Color(0x7CA986));
    private static final Palette RESOURCE = new Palette(new Color(0xF8EEDB), new Color(0xC9A466));
    private static final Palette PERSPECTIVE = new Palette(new Color(0xDCE9FF), new Color(0x5B7FC7));
    private static final Palette VISION_WINDOW = new Palette(new Color(0xEDE4FA), new Color(0x8E6FBF));
    private static final Palette VISION_TEMPLATE = new Palette(new Color(0xF6E7F1), new Color(0xB06AA0));
    private static final Palette SCRIPT = new Palette(new Color(0xE0F2EF), new Color(0x5E9C93));
    private static final Palette OTHER = new Palette(new Color(0xF1F2F4), new Color(0xB6BCC6));

    private static final BasicStroke EDGE_STROKE = new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final BasicStroke THIN_STROKE = new BasicStroke(1.2f);
    private static final BasicStroke ACCENT_STROKE = new BasicStroke(2.4f);

    private final Map<String, NodeBox> boxes = new LinkedHashMap<>();
    private final List<EdgeLine> edges = new ArrayList<>();

    private String selectedId;
    private Consumer<String> selectionListener;
    private Dimension preferredSize = new Dimension(480, 220);
    private Font titleFont;
    private Font captionFont;
    private Font edgeFont;
    private Font hintFont;

    public FlowGraphPanel() {
        setOpaque(true);
        setBackground(BACKGROUND);
        setToolTipText(""); // registers with the tooltip manager; text comes from getToolTipText(MouseEvent)
        MouseAdapter mouse = new MouseHandler();
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        updateFonts();
    }

    /** Replaces the rendered graph. Safe to call with null or empty lists. */
    public void setGraph(List<GraphNode> nodes, List<GraphEdge> edges) {
        rebuild(nodes == null ? List.of() : nodes, edges == null ? List.of() : edges);
        if (selectedId != null && !boxes.containsKey(selectedId)) selectedId = null;
        revalidate();
        repaint();
    }

    /** Listener invoked with the selected node id, or null when the selection is cleared. */
    public void setSelectionListener(Consumer<String> listener) {
        this.selectionListener = listener;
    }

    /** Clears the selection without notifying the listener. */
    public void clearSelection() {
        if (selectedId != null) {
            selectedId = null;
            repaint();
        }
    }

    /** Selected node id, or null when nothing is selected. */
    public String getSelectedNodeId() {
        return selectedId;
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(preferredSize);
    }

    @Override
    public void setFont(Font font) {
        super.setFont(font);
        updateFonts();
    }

    private void updateFonts() {
        Font base = getFont() != null ? getFont() : UIManager.getFont("Label.font");
        if (base == null) base = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        titleFont = base.deriveFont(Font.BOLD, 13f);
        captionFont = base.deriveFont(Font.PLAIN, 11f);
        edgeFont = base.deriveFont(Font.PLAIN, 10.5f);
        hintFont = base.deriveFont(Font.PLAIN, 13f);
    }

    // ------------------------------------------------------------------ layout

    private void rebuild(List<GraphNode> nodes, List<GraphEdge> rawEdges) {
        boxes.clear();
        edges.clear();

        Map<String, GraphNode> byId = new LinkedHashMap<>();
        for (GraphNode node : nodes) {
            if (node != null && node.id() != null) byId.putIfAbsent(node.id(), node);
        }
        Map<String, List<String>> outgoing = new LinkedHashMap<>();
        Map<String, List<String>> incoming = new LinkedHashMap<>();
        for (String id : byId.keySet()) {
            outgoing.put(id, new ArrayList<>());
            incoming.put(id, new ArrayList<>());
        }

        List<GraphEdge> usable = new ArrayList<>();
        for (GraphEdge edge : rawEdges) {
            if (edge == null || edge.from() == null || edge.to() == null) continue;
            if (edge.from().equals(edge.to())) continue; // self-edge carries no layout meaning
            if (!byId.containsKey(edge.from()) || !byId.containsKey(edge.to())) continue; // dangling
            usable.add(edge);
            outgoing.get(edge.from()).add(edge.to());
            incoming.get(edge.to()).add(edge.from());
        }

        Map<String, Integer> column = new LinkedHashMap<>();
        Map<String, Integer> indegree = new LinkedHashMap<>();
        for (String id : byId.keySet()) {
            column.put(id, 0);
            indegree.put(id, incoming.get(id).size());
        }

        // Kahn's algorithm gives longest-path columns on the acyclic part; cycles are handled below.
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : indegree.entrySet()) {
            if (entry.getValue() == 0) queue.add(entry.getKey());
        }
        Set<String> resolved = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            String from = queue.poll();
            if (!resolved.add(from)) continue;
            for (String to : outgoing.get(from)) {
                column.merge(to, Math.min(MAX_COLUMN, column.get(from) + 1), Math::max);
                if (indegree.merge(to, -1, Integer::sum) == 0) queue.add(to);
            }
        }
        // Leftover nodes sit in a cycle: anchor them after their resolved predecessors and stop.
        for (String id : byId.keySet()) {
            if (resolved.contains(id)) continue;
            int candidate = 0;
            for (String from : incoming.get(id)) {
                candidate = Math.max(candidate, Math.min(MAX_COLUMN, column.get(from) + 1));
            }
            column.put(id, candidate);
        }

        TreeMap<Integer, List<String>> columns = new TreeMap<>();
        for (String id : byId.keySet()) columns.computeIfAbsent(column.get(id), key -> new ArrayList<>()).add(id);

        int rows = columns.values().stream().mapToInt(List::size).max().orElse(0);
        int stackHeight = rows * NODE_H + Math.max(0, rows - 1) * ROW_GAP;
        int columnCount = columns.isEmpty() ? 0 : columns.lastKey() + 1;

        for (Map.Entry<Integer, List<String>> entry : columns.entrySet()) {
            List<String> ids = entry.getValue();
            int total = ids.size() * NODE_H + Math.max(0, ids.size() - 1) * ROW_GAP;
            int x = MARGIN + entry.getKey() * (NODE_W + COL_GAP);
            int y = MARGIN + (stackHeight - total) / 2;
            for (String id : ids) {
                GraphNode node = byId.get(id);
                boxes.put(id, new NodeBox(id, node.label(), node.kind(), node.detail(), x, y));
                y += NODE_H + ROW_GAP;
            }
        }
        for (GraphEdge edge : usable) {
            edges.add(new EdgeLine(boxes.get(edge.from()), boxes.get(edge.to()), edge.label()));
        }

        int contentWidth = columnCount * NODE_W + Math.max(0, columnCount - 1) * COL_GAP;
        preferredSize = new Dimension(Math.max(480, contentWidth + MARGIN * 2),
                Math.max(220, stackHeight + MARGIN * 2));
    }

    // ---------------------------------------------------------------- painting

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g2 = (Graphics2D) graphics.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            if (boxes.isEmpty()) {
                paintEmptyState(g2);
                return;
            }
            for (EdgeLine edge : edges) paintEdge(g2, edge, false);
            for (EdgeLine edge : edges) paintEdge(g2, edge, true);
            for (NodeBox box : boxes.values()) paintNode(g2, box);
        } finally {
            g2.dispose();
        }
    }

    private void paintEmptyState(Graphics2D g2) {
        g2.setFont(hintFont);
        FontMetrics fm = g2.getFontMetrics();
        String message = "Select a tag and run a scan";
        g2.setColor(HINT);
        g2.drawString(message, (getWidth() - fm.stringWidth(message)) / 2,
                (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
    }

    private void paintNode(Graphics2D g2, NodeBox box) {
        boolean selected = box.id().equals(selectedId);
        Palette palette = paletteFor(box.kind());
        Color fill = palette.fill();
        Color border = palette.line();
        if (selected) {
            fill = mix(fill, Color.WHITE, 0.5);
            border = ACCENT;
        }

        RoundRectangle2D shape = new RoundRectangle2D.Double(box.x(), box.y(), NODE_W, NODE_H, CORNER, CORNER);
        g2.setColor(fill);
        g2.fill(shape);
        g2.setColor(border);
        g2.setStroke(selected ? ACCENT_STROKE : THIN_STROKE);
        g2.draw(shape);

        boolean hasKind = box.kind() != null && !box.kind().isBlank();
        g2.setFont(titleFont);
        FontMetrics titleMetrics = g2.getFontMetrics();
        g2.setColor(TITLE);
        String title = box.label() == null || box.label().isBlank() ? box.id() : box.label();
        List<String> lines = labelLines(title, titleMetrics, NODE_W - 28);
        int baseline = box.y() + 16 + titleMetrics.getAscent();
        for (String line : lines) {
            g2.drawString(line, box.x() + 14, baseline);
            baseline += titleMetrics.getHeight();
        }

        if (hasKind) {
            String caption = box.detail() == null || box.detail().isBlank()
                    ? box.kind()
                    : box.detail();
            g2.setFont(captionFont);
            FontMetrics captionMetrics = g2.getFontMetrics();
            g2.setColor(selected ? ACCENT.darker() : CAPTION);
            List<String> captionLines = captionLines(caption, captionMetrics, NODE_W - 28);
            int lineHeight = captionMetrics.getHeight();
            int captionBaseline = box.y() + NODE_H - 10
                    - (captionLines.size() - 1) * lineHeight;
            for (String line : captionLines) {
                g2.drawString(line, box.x() + 14, captionBaseline);
                captionBaseline += lineHeight;
            }
        }
    }

    /** Caption: one line when it fits, otherwise two split at a separator near the middle. */
    private static List<String> captionLines(String text, FontMetrics metrics, int maxWidth) {
        if (text == null) {
            return List.of("");
        }
        if (metrics.stringWidth(text) <= maxWidth) {
            return List.of(text);
        }
        int middle = text.length() / 2;
        int best = -1;
        int index = text.indexOf(" · ");
        while (index >= 0) {
            if (best < 0 || Math.abs(index - middle) < Math.abs(best - middle)) {
                best = index;
            }
            index = text.indexOf(" · ", index + 3);
        }
        if (best < 0) {
            return labelLines(text, metrics, maxWidth);
        }
        String first = text.substring(0, best).trim();
        String second = text.substring(best + 3).trim();
        if (first.isEmpty() || second.isEmpty()) {
            return labelLines(text, metrics, maxWidth);
        }
        return List.of(ellipsize(first, metrics, maxWidth),
                ellipsize(second, metrics, maxWidth));
    }

    /** One line when it fits, otherwise two split near a path or provider boundary. */
    private static List<String> labelLines(String text, FontMetrics metrics, int maxWidth) {
        if (text == null) {
            return List.of("");
        }
        if (metrics.stringWidth(text) <= maxWidth) {
            return List.of(text);
        }
        int middle = text.length() / 2;
        int best = -1;
        for (int i = 1; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            if (c == '/' || c == ']') {
                if (best < 0 || Math.abs(i - middle) < Math.abs(best - middle)) {
                    best = i;
                }
            }
        }
        if (best < 0) {
            return List.of(ellipsize(text, metrics, maxWidth));
        }
        String first = text.substring(0, best + 1).trim();
        String second = text.substring(best + 1).trim();
        if (second.startsWith("/")) {
            second = second.substring(1);
        }
        if (first.isEmpty() || second.isEmpty()) {
            return List.of(ellipsize(text, metrics, maxWidth));
        }
        return List.of(ellipsize(first, metrics, maxWidth),
                ellipsize(second, metrics, maxWidth));
    }

    private void paintEdge(Graphics2D g2, EdgeLine edge, boolean labelPass) {
        NodeBox from = edge.from();
        NodeBox to = edge.to();
        if (from == null || to == null) return;

        double startX = from.x() + NODE_W;
        double startY = from.y() + NODE_H / 2.0;
        double endX = to.x();
        double endY = to.y() + NODE_H / 2.0;
        double labelX;
        double labelY;
        double tipX;
        double tipY;
        double tipAngle;
        Path2D path = new Path2D.Double();

        if (endX - startX > 40) {
            double midX = (startX + endX) / 2.0;
            path.moveTo(startX, startY);
            if (Math.abs(endY - startY) < 1.0) {
                path.lineTo(endX - 2, endY);
            } else {
                path.lineTo(midX, startY);
                path.lineTo(midX, endY);
                path.lineTo(endX - 2, endY);
            }
            labelX = midX;
            labelY = (startY + endY) / 2.0;
            tipX = endX;
            tipY = endY;
            tipAngle = 0;
        } else {
            // Same column or a backwards (cycle) edge: straight segment trimmed to both box borders.
            double ax = from.x() + NODE_W / 2.0;
            double ay = from.y() + NODE_H / 2.0;
            double bx = to.x() + NODE_W / 2.0;
            double by = to.y() + NODE_H / 2.0;
            double length = Math.hypot(bx - ax, by - ay);
            if (length < 1) return;
            double ux = (bx - ax) / length;
            double uy = (by - ay) / length;
            double inset = borderDistance(ux, uy);
            if (length < inset * 2 + 6) return;
            double shift = ux < -0.1 ? 10 : 0; // bow cycle edges aside so they miss the forward one
            double nx = -uy * shift;
            double ny = ux * shift;
            double sx = ax + ux * inset + nx;
            double sy = ay + uy * inset + ny;
            double tx = bx - ux * inset + nx;
            double ty = by - uy * inset + ny;
            path.moveTo(sx, sy);
            path.lineTo(tx, ty);
            labelX = (sx + tx) / 2.0;
            labelY = (sy + ty) / 2.0;
            tipX = tx;
            tipY = ty;
            tipAngle = Math.atan2(uy, ux);
        }

        if (!labelPass) {
            g2.setColor(EDGE);
            g2.setStroke(EDGE_STROKE);
            g2.draw(path);
            g2.fill(arrowHead(tipX, tipY, tipAngle));
            return;
        }

        if (edge.label() != null && !edge.label().isBlank()) {
            g2.setFont(edgeFont);
            FontMetrics fm = g2.getFontMetrics();
            String text = ellipsize(edge.label(), fm, COL_GAP - 16);
            int width = fm.stringWidth(text);
            int height = fm.getHeight();
            g2.setColor(getBackground());
            g2.fillRoundRect((int) Math.round(labelX - width / 2.0) - 4,
                    (int) Math.round(labelY - height / 2.0), width + 8, height, 8, 8);
            g2.setColor(EDGE_LABEL);
            g2.drawString(text, (float) (labelX - width / 2.0),
                    (float) (labelY - (fm.getAscent() + fm.getDescent()) / 2.0 + fm.getAscent()));
        }
    }

    /** Distance from a box centre to its border along the unit vector (ux, uy). */
    private static double borderDistance(double ux, double uy) {
        double tx = Math.abs(ux) < 1e-6 ? Double.MAX_VALUE : NODE_W / 2.0 / Math.abs(ux);
        double ty = Math.abs(uy) < 1e-6 ? Double.MAX_VALUE : NODE_H / 2.0 / Math.abs(uy);
        return Math.min(tx, ty);
    }

    private static Path2D arrowHead(double tipX, double tipY, double angle) {
        double length = 9.5;
        double halfWidth = 4.2;
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        Path2D head = new Path2D.Double();
        head.moveTo(tipX, tipY);
        head.lineTo(tipX - length * cos + halfWidth * sin, tipY - length * sin - halfWidth * cos);
        head.lineTo(tipX - length * cos - halfWidth * sin, tipY - length * sin + halfWidth * cos);
        head.closePath();
        return head;
    }

    // -------------------------------------------------------------- interaction

    private NodeBox nodeAt(int x, int y) {
        for (NodeBox box : boxes.values()) {
            if (x >= box.x() && x <= box.x() + NODE_W && y >= box.y() && y <= box.y() + NODE_H) return box;
        }
        return null;
    }

    private void select(String id) {
        if (Objects.equals(selectedId, id)) return;
        selectedId = id;
        repaint();
        if (selectionListener != null) selectionListener.accept(id);
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        NodeBox box = event == null ? null : nodeAt(event.getX(), event.getY());
        if (box == null) return null;
        String title = box.label() == null || box.label().isBlank() ? box.id() : box.label();
        String caption = box.detail() == null || box.detail().isBlank()
                ? (box.kind() == null ? "" : box.kind())
                : box.detail();
        return "<html><b>" + escapeHtml(title) + "</b>"
                + (caption.isBlank() ? "" : "<br>" + escapeHtml(caption))
                + "<br><font color='#6B7280'>" + escapeHtml(box.id()) + "</font></html>";
    }

    private final class MouseHandler extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent event) {
            if (!SwingUtilities.isLeftMouseButton(event)) return;
            NodeBox box = nodeAt(event.getX(), event.getY());
            select(box == null ? null : box.id());
        }

        @Override
        public void mouseMoved(MouseEvent event) {
            boolean overNode = nodeAt(event.getX(), event.getY()) != null;
            setCursor(Cursor.getPredefinedCursor(overNode ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            mouseMoved(event);
        }

        @Override
        public void mouseExited(MouseEvent event) {
            setCursor(Cursor.getDefaultCursor());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static Palette paletteFor(String kind) {
        if (kind == null) return OTHER;
        return switch (kind.toLowerCase(Locale.ROOT)) {
            case "source" -> SOURCE;
            case "tag" -> TAG;
            case "perspective" -> PERSPECTIVE;
            case "vision-window" -> VISION_WINDOW;
            case "vision-template" -> VISION_TEMPLATE;
            case "named-query" -> RESOURCE;
            case "script" -> SCRIPT;
            case "resource" -> RESOURCE;
            default -> OTHER;
        };
    }

    private static Color mix(Color base, Color other, double ratio) {
        double t = Math.max(0, Math.min(1, ratio));
        return new Color(
                (int) Math.round(base.getRed() + (other.getRed() - base.getRed()) * t),
                (int) Math.round(base.getGreen() + (other.getGreen() - base.getGreen()) * t),
                (int) Math.round(base.getBlue() + (other.getBlue() - base.getBlue()) * t));
    }

    private static String ellipsize(String text, FontMetrics metrics, int maxWidth) {
        if (text == null) return "";
        if (metrics.stringWidth(text) <= maxWidth) return text;
        String suffix = "\u2026";
        int suffixWidth = metrics.stringWidth(suffix);
        if (suffixWidth > maxWidth) return "";
        StringBuilder builder = new StringBuilder(text);
        while (!builder.isEmpty() && metrics.stringWidth(builder.toString()) + suffixWidth > maxWidth) {
            builder.deleteCharAt(builder.length() - 1);
        }
        return builder + suffix;
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Fill and border for one node kind. */
    private record Palette(Color fill, Color line) { }

    /** Node placed at its computed pixel position. */
    private record NodeBox(String id, String label, String kind, String detail, int x, int y) { }

    /** Edge resolved to two placed nodes. */
    private record EdgeLine(NodeBox from, NodeBox to, String label) { }
}
