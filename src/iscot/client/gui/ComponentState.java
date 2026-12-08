package iscot.client.gui;

import java.awt.*;
import javax.swing.*;

public abstract class ComponentState extends JPanel {

    private boolean ativo;

    protected ComponentState() {
        setPreferredSize(new Dimension(100, 100));
        setOpaque(false);
    }

    public final boolean isAtivo() {
        return ativo;
    }

    public final void setAtivo(boolean ativo) {
        // Se já estamos na thread do Swing (EDT), atualiza logo o estado, para que
        // um isAtivo() feito a seguir já veja o valor novo. Senão, passa para a EDT.
        if (SwingUtilities.isEventDispatchThread()) {
            this.ativo = ativo;
            repaint();
        } else {
            SwingUtilities.invokeLater(() -> setAtivo(ativo));
        }
    }

    protected final Color corEstado() {
        return ativo
            ? new Color(30, 160, 75)
            : new Color(165, 170, 175);
    }

    @Override
    protected abstract void paintComponent(Graphics g);
}