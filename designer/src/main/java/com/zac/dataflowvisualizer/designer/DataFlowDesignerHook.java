package com.zac.dataflowvisualizer.designer;

import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.designer.model.AbstractDesignerModuleHook;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.model.menu.JMenuMerge;
import com.inductiveautomation.ignition.designer.model.menu.MenuBarMerge;
import com.inductiveautomation.ignition.designer.model.menu.WellKnownMenuConstants;
import com.zac.dataflowvisualizer.common.ModuleMeta;
import java.awt.event.ActionEvent;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.SwingUtilities;

/**
 * Designer hook for the Data Flow Visualizer.
 *
 * <p>Phase 0: a Tools menu item that opens a modeless spike window. The window owns
 * all per-project state, so {@link #shutdown()} disposes it instead of leaving a
 * stale DesignerContext behind.</p>
 */
public class DataFlowDesignerHook extends AbstractDesignerModuleHook {

    private static final Logger LOG = Logger.getLogger(DataFlowDesignerHook.class.getName());

    private DesignerContext context;
    private DataFlowDialog dialog;

    @Override
    public void startup(DesignerContext context, LicenseState activationState) {
        this.context = context;
        LOG.info(ModuleMeta.MODULE_NAME + " Designer hook started for project "
                + (context.getProject() == null ? "<none>" : context.getProject().getName()));
    }

    @Override
    public void shutdown() {
        SwingUtilities.invokeLater(() -> {
            if (dialog != null) {
                dialog.dispose();
                dialog = null;
            }
        });
        context = null;
        LOG.info(ModuleMeta.MODULE_NAME + " Designer hook stopped");
    }

    @Override
    public MenuBarMerge getModuleMenu() {
        Action action = new AbstractAction(ModuleMeta.MODULE_NAME) {
            @Override
            public void actionPerformed(ActionEvent event) {
                showWindow();
            }
        };

        JMenuMerge tools = new JMenuMerge(WellKnownMenuConstants.TOOLS_MENU_NAME);
        tools.add(action);

        MenuBarMerge menu = new MenuBarMerge(ModuleMeta.MODULE_ID);
        menu.add(WellKnownMenuConstants.TOOLS_MENU_LOCATION, tools);
        return menu;
    }

    private void showWindow() {
        DesignerContext current = context;
        if (current == null) {
            LOG.warning("Tools action fired before Designer startup; ignoring");
            return;
        }
        try {
            if (dialog == null) {
                dialog = new DataFlowDialog(current, current.getFrame());
            }
            dialog.setVisible(true);
            dialog.toFront();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Failed to open " + ModuleMeta.MODULE_NAME, e);
        }
    }
}
