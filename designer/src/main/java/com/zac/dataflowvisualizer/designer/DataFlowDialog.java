package com.zac.dataflowvisualizer.designer;

import com.inductiveautomation.ignition.common.tags.model.TagPath;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.tags.tree.selection.TagSelectionComponent;
import com.inductiveautomation.ignition.designer.tags.tree.selection.TagSelectionTreePanel;
import com.zac.dataflowvisualizer.common.model.GraphModel;
import com.zac.dataflowvisualizer.common.model.TagInfo;
import com.zac.dataflowvisualizer.common.model.UsageRecord;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import com.zac.dataflowvisualizer.designer.model.ScanOptions;
import com.zac.dataflowvisualizer.designer.model.ScanResult;
import com.zac.dataflowvisualizer.designer.scan.GraphBuilder;
import com.zac.dataflowvisualizer.designer.scan.ProjectScanner;
import com.zac.dataflowvisualizer.designer.spike.SpikeReport;
import com.zac.dataflowvisualizer.designer.spike.SpikeRunner;
import com.zac.dataflowvisualizer.designer.ui.FlowGraphPanel;
import com.zac.dataflowvisualizer.designer.ui.LocateService;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/**
 * Phase 1 tool window: tag tree, upstream source, usage table, and simple graph.
 *
 * <p>The Diagnostics tab keeps the Phase 0 spike probes available until every
 * capability they check has been confirmed in a live Designer.</p>
 */
public final class DataFlowDialog extends JDialog {

    private final DesignerContext context;
    private final TagSelectionComponent tagSelector;
    private final LocateService locateService;

    private final JTextField pathField = new JTextField();
    private final JCheckBox perspectiveBox = new JCheckBox("Perspective", true);
    private final JCheckBox visionBox = new JCheckBox("Vision", true);
    private final JCheckBox searchBox = new JCheckBox("Search providers", true);
    private final JCheckBox inheritedBox = new JCheckBox("Inherited", false);
    private final JCheckBox groupBox = new JCheckBox("Group by resource", true);
    private final JButton runButton = new JButton("Run scan");
    private final JButton copyButton = new JButton("Copy report");
    private final JButton warningsButton = new JButton("Warnings");
    private final JButton diagnosticsButton = new JButton("Run diagnostics");

    private final JLabel statusLabel = new JLabel("Ready");
    private final JLabel sourceLabel = new JLabel(" ");

    private final FlowGraphPanel graphPanel = new FlowGraphPanel();
    private final DefaultTableModel tableModel = new DefaultTableModel(
            new Object[]{"Resource", "Kind", "Usage", "Confidence", "Location", "Detail"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(tableModel);
    private final List<ScanHit> hitRows = new ArrayList<>();

    private final JTextArea diagnosticsArea = new JTextArea();

    private List<String> warnings = List.of();
    private ScanResult lastResult;
    private String lastTagPath = "";

    public DataFlowDialog(DesignerContext context, Frame owner) {
        super(owner, "Data Flow Visualizer — Phase 1", false);
        this.context = context;
        this.tagSelector = TagSelectionTreePanel.fullBrowseTree(context);
        this.locateService = new LocateService(context);
        graphPanel.setSelectionListener(this::highlightEvidenceForNode);

        setDefaultCloseOperation(HIDE_ON_CLOSE);
        setLayout(new BorderLayout());

        add(buildHeader(), BorderLayout.NORTH);

        JComponent selector = asComponent(tagSelector);
        selector.setPreferredSize(new Dimension(320, 640));
        selector.setBorder(BorderFactory.createTitledBorder("Tags"));

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Trace", buildTrace());
        tabs.addTab("Diagnostics", buildDiagnostics());

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, selector, tabs);
        split.setResizeWeight(0.22);
        split.setBorder(null);
        add(split, BorderLayout.CENTER);

        add(buildStatusBar(), BorderLayout.SOUTH);

        setSize(new Dimension(1280, 800));
        setMinimumSize(new Dimension(900, 560));
        setLocationRelativeTo(owner);
    }

    private JComponent buildHeader() {
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBorder(BorderFactory.createEmptyBorder(8, 8, 6, 8));

        pathField.setEditable(false);
        pathField.setToolTipText("Canonical path taken from the tag tree selection");

        JPanel first = new JPanel(new BorderLayout(8, 0));
        JPanel labelPanel = new JPanel(new BorderLayout(6, 0));
        labelPanel.add(new JLabel("Tag:"), BorderLayout.WEST);
        labelPanel.add(pathField, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.add(runButton);
        actions.add(copyButton);
        runButton.addActionListener(e -> runScan());
        copyButton.addActionListener(e -> copyReport());

        first.add(labelPanel, BorderLayout.CENTER);
        first.add(actions, BorderLayout.EAST);

        JPanel second = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 4));
        second.add(perspectiveBox);
        second.add(visionBox);
        second.add(searchBox);
        second.add(inheritedBox);
        second.add(groupBox);
        warningsButton.setEnabled(false);
        warningsButton.addActionListener(e -> showWarnings());
        second.add(warningsButton);

        header.add(first);
        header.add(second);
        return header;
    }

    private JComponent buildTrace() {
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(280);
        table.getColumnModel().getColumn(1).setPreferredWidth(110);
        table.getColumnModel().getColumn(2).setPreferredWidth(150);
        table.getColumnModel().getColumn(3).setPreferredWidth(110);
        table.getColumnModel().getColumn(4).setPreferredWidth(220);
        table.getColumnModel().getColumn(5).setPreferredWidth(300);
        table.setDefaultRenderer(Object.class, new TooltipRenderer());
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2) {
                    locateSelected();
                }
            }
        });

        JScrollPane graphScroll = new JScrollPane(graphPanel);
        graphScroll.setBorder(BorderFactory.createTitledBorder("Data flow"));
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createTitledBorder("Evidence (double-click to locate)"));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, graphScroll, tableScroll);
        split.setResizeWeight(0.45);
        split.setBorder(null);
        return split;
    }

    private JComponent buildDiagnostics() {
        diagnosticsArea.setEditable(false);
        diagnosticsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        diagnosticsArea.setText("Phase 0 spike probes: environment, resource inventory, "
                + "tag config, Vision access, search providers.");

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        top.add(diagnosticsButton);
        diagnosticsButton.addActionListener(e -> runDiagnostics());

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(top, BorderLayout.NORTH);
        panel.add(new JScrollPane(diagnosticsArea), BorderLayout.CENTER);
        return panel;
    }

    private JComponent buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setBorder(BorderFactory.createEmptyBorder(4, 8, 6, 8));
        bar.add(sourceLabel, BorderLayout.CENTER);
        bar.add(statusLabel, BorderLayout.EAST);
        return bar;
    }

    private void runScan() {
        TagPath selected = tagSelector.getSelectedTagPath();
        if (selected == null) {
            JOptionPane.showMessageDialog(this, "Select a tag in the tree first.",
                    "No tag selected", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        final String canonical = selected.toStringFull();
        lastTagPath = canonical;
        pathField.setText(canonical);
        tableModel.setRowCount(0);
        hitRows.clear();
        warnings = List.of();
        warningsButton.setEnabled(false);
        warningsButton.setText("Warnings");
        graphPanel.setGraph(List.of(), List.of());
        sourceLabel.setText("Scanning " + canonical + " …");
        statusLabel.setText("Scanning…");
        runButton.setEnabled(false);

        ScanOptions options = new ScanOptions(
                perspectiveBox.isSelected(),
                visionBox.isSelected(),
                searchBox.isSelected(),
                inheritedBox.isSelected(),
                groupBox.isSelected(),
                30);

        new SwingWorker<ScanResult, Void>() {
            @Override
            protected ScanResult doInBackground() {
                return ProjectScanner.scan(context, canonical, options);
            }

            @Override
            protected void done() {
                try {
                    apply(get());
                } catch (Exception e) {
                    sourceLabel.setText("Scan failed: " + e);
                    statusLabel.setText("Failed");
                } finally {
                    runButton.setEnabled(true);
                }
            }
        }.execute();
    }

    private void apply(ScanResult result) {
        lastResult = result;
        hitRows.clear();
        tableModel.setRowCount(0);
        for (ScanHit hit : result.hits()) {
            hitRows.add(hit);
            UsageRecord record = hit.record();
            tableModel.addRow(new Object[]{
                    shortResource(record.resourcePath()),
                    record.resourceKind().label(),
                    record.usageType().label(),
                    record.confidence().label(),
                    record.location(),
                    record.detail()});
        }

        GraphModel graph = GraphBuilder.build(result, groupBox.isSelected());
        graphPanel.setGraph(graph.nodes(), graph.edges());

        warnings = result.warnings();
        warningsButton.setText("Warnings (" + warnings.size() + ")");
        warningsButton.setEnabled(!warnings.isEmpty());

        TagInfo tag = result.tag();
        if (tag == null) {
            sourceLabel.setText("Tag configuration unavailable");
        } else {
            String upstream = tag.source() != null && tag.source().isPresent()
                    ? " ← " + tag.source().display()
                    : "";
            sourceLabel.setText(tag.path() + "  [" + tag.tagType() + "]" + upstream);
        }

        StringBuilder counts = new StringBuilder();
        result.scannerCounts().forEach((scanner, count) ->
                counts.append(counts.isEmpty() ? "" : ", ").append(scanner).append("=").append(count));
        statusLabel.setText(result.hits().size() + " usage(s) in "
                + result.durationMs() + " ms" + (counts.isEmpty() ? "" : " (" + counts + ")"));
    }

    /** Graph node click -> select the matching evidence rows. */
    private void highlightEvidenceForNode(String nodeId) {
        if (hitRows.isEmpty()) {
            return;
        }
        table.clearSelection();

        if (GraphBuilder.TAG_ID.equals(nodeId)) {
            table.selectAll();
            statusLabel.setText(hitRows.size() + " evidence row(s) for the selected tag");
            return;
        }
        if (nodeId == null) {
            return;
        }
        if (nodeId.startsWith(GraphBuilder.ROW_PREFIX)) {
            try {
                int modelRow = Integer.parseInt(
                        nodeId.substring(GraphBuilder.ROW_PREFIX.length()));
                if (modelRow >= 0 && modelRow < tableModel.getRowCount()) {
                    int viewRow = table.convertRowIndexToView(modelRow);
                    if (viewRow >= 0) {
                        table.addRowSelectionInterval(viewRow, viewRow);
                        table.scrollRectToVisible(table.getCellRect(viewRow, 0, true));
                        statusLabel.setText("1 evidence row · "
                                + shortResource(hitRows.get(modelRow).record().resourcePath()));
                    }
                }
            } catch (NumberFormatException ignored) {
                // Not a row node; nothing to select.
            }
            return;
        }
        if (!nodeId.startsWith(GraphBuilder.RESOURCE_PREFIX)) {
            return;
        }

        String rest = nodeId.substring(GraphBuilder.RESOURCE_PREFIX.length());
        String path = rest;
        String qualifier = null;
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            path = rest.substring(0, hash);
            qualifier = rest.substring(hash + 1);
        }

        List<Integer> modelRows = rowsFor(path, qualifier);
        if (modelRows.isEmpty()) {
            return;
        }

        int firstViewRow = -1;
        for (int modelRow : modelRows) {
            int viewRow = table.convertRowIndexToView(modelRow);
            if (viewRow < 0) {
                continue;
            }
            table.addRowSelectionInterval(viewRow, viewRow);
            if (firstViewRow < 0) {
                firstViewRow = viewRow;
            }
        }
        if (firstViewRow >= 0) {
            table.scrollRectToVisible(table.getCellRect(firstViewRow, 0, true));
            statusLabel.setText(modelRows.size() + " evidence row(s) · "
                    + shortResource(path));
        }
    }

    private List<Integer> rowsFor(String path, String qualifier) {
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < hitRows.size(); i++) {
            UsageRecord record = hitRows.get(i).record();
            if (!record.resourcePath().equals(path)) {
                continue;
            }
            if (qualifier == null || matchesQualifier(record, qualifier)) {
                rows.add(i);
            }
        }
        return rows;
    }

    private static boolean matchesQualifier(UsageRecord record, String qualifier) {
        if (qualifier.startsWith("bind:")) {
            return ("view :: " + qualifier.substring("bind:".length()))
                    .equals(record.location());
        }
        if (qualifier.startsWith("via:")) {
            return qualifier.substring("via:".length()).equals(record.via());
        }
        if ("other".equals(qualifier)) {
            return record.via() == null && !isViewBindingUsage(record);
        }
        return true;
    }

    private static boolean isViewBindingUsage(UsageRecord record) {
        return record.resourceKind() == com.zac.dataflowvisualizer.common.model.ResourceKind.PERSPECTIVE_VIEW
                && record.location() != null
                && record.location().startsWith("view :: ")
                && (record.usageType()
                == com.zac.dataflowvisualizer.common.model.UsageType.DIRECT_TAG_BINDING
                || record.usageType()
                == com.zac.dataflowvisualizer.common.model.UsageType.INDIRECT_TAG_BINDING
                || record.usageType()
                == com.zac.dataflowvisualizer.common.model.UsageType.TAG_EXPRESSION_BINDING);
    }

    private void locateSelected() {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            return;
        }
        int modelRow = table.convertRowIndexToModel(viewRow);
        if (modelRow < 0 || modelRow >= hitRows.size()) {
            return;
        }
        ScanHit hit = hitRows.get(modelRow);
        boolean located = locateService.locate(hit);
        statusLabel.setText(located
                ? "Opened " + hit.record().location()
                : "Locate is not available for this resource");
    }

    private void runDiagnostics() {
        TagPath selected = tagSelector.getSelectedTagPath();
        String tagPath = selected == null ? lastTagPath : selected.toStringFull();
        if (tagPath == null || tagPath.isBlank()) {
            diagnosticsArea.setText("Select a tag first.");
            return;
        }

        diagnosticsButton.setEnabled(false);
        diagnosticsArea.setText("Running Phase 0 probes for " + tagPath + " …\n");
        SpikeRunner runner = new SpikeRunner(context, tagPath);
        new SwingWorker<SpikeReport, Void>() {
            @Override
            protected SpikeReport doInBackground() {
                return runner.run();
            }

            @Override
            protected void done() {
                try {
                    diagnosticsArea.setText(get().logText());
                    diagnosticsArea.setCaretPosition(0);
                } catch (Exception e) {
                    diagnosticsArea.setText("Diagnostics failed: " + e + "\n");
                } finally {
                    diagnosticsButton.setEnabled(true);
                }
            }
        }.execute();
    }

    private void showWarnings() {
        JTextArea area = new JTextArea(String.join("\n", warnings));
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setCaretPosition(0);
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(720, 300));
        JOptionPane.showMessageDialog(this, scroll, "Scan warnings",
                JOptionPane.WARNING_MESSAGE);
    }

    private void copyReport() {
        if (lastResult == null) {
            statusLabel.setText("Run a scan first");
            return;
        }
        StringBuilder text = new StringBuilder();
        text.append("Tag: ").append(lastTagPath).append('\n');
        TagInfo tag = lastResult.tag();
        if (tag != null) {
            text.append("Type: ").append(tag.tagType()).append('\n');
            if (tag.source() != null && tag.source().isPresent()) {
                text.append("Upstream: ").append(tag.source().kind())
                        .append(' ').append(tag.source().display()).append('\n');
            }
        }
        text.append('\n');
        for (int column = 0; column < tableModel.getColumnCount(); column++) {
            text.append(tableModel.getColumnName(column));
            text.append(column + 1 == tableModel.getColumnCount() ? '\n' : '\t');
        }
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            for (int column = 0; column < tableModel.getColumnCount(); column++) {
                text.append(tableModel.getValueAt(row, column));
                text.append(column + 1 == tableModel.getColumnCount() ? '\n' : '\t');
            }
        }
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(text.toString()), null);
        statusLabel.setText("Report copied to clipboard");
    }

    private static String shortResource(String path) {
        int first = path.indexOf('/');
        if (first > 0 && first + 1 < path.length()
                && path.substring(0, first).indexOf('.') >= 0) {
            return path.substring(first + 1);
        }
        return path;
    }

    private static JComponent asComponent(TagSelectionComponent selector) {
        if (selector instanceof JComponent component) {
            return component;
        }
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(new JLabel("Unsupported tag selector: " + selector.getClass().getName()),
                BorderLayout.NORTH);
        return wrapper;
    }

    /** Shows the full cell text as a tooltip, which matters for long detail strings. */
    private static final class TooltipRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component component = super.getTableCellRendererComponent(
                    table, value, isSelected, hasFocus, row, column);
            String text = value == null ? "" : value.toString();
            setToolTipText(text.isEmpty() ? null : text);
            return component;
        }
    }
}
