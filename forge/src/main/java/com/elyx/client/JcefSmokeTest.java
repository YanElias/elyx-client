package com.elyx.client;

import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;

/**
 * Standalone JCEF smoke test. This verifies native startup and HTML rendering
 * before the browser is connected to Minecraft's LWJGL renderer.
 */
public final class JcefSmokeTest {
    private JcefSmokeTest() {
    }

    public static void main(String[] args) throws Exception {
        final File htmlFile = new File("../interface/index.html").getCanonicalFile();
        if (!htmlFile.isFile()) {
            throw new IllegalStateException("ELYX HTML file not found: " + htmlFile);
        }

        CefAppBuilder builder = new CefAppBuilder();
        builder.getCefSettings().windowless_rendering_enabled = false;
        builder.setAppHandler(new MavenCefAppHandlerAdapter() {
        });

        final CefApp app = builder.build();
        final CefClient client = app.createClient();
        final CefBrowser browser = client.createBrowser(htmlFile.toURI().toString(), false, false);

        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                JFrame frame = new JFrame("ELYX — JCEF test");
                frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
                frame.setLayout(new BorderLayout());
                frame.add(browser.getUIComponent(), BorderLayout.CENTER);
                frame.setSize(1100, 700);
                frame.setLocationRelativeTo(null);
                frame.addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowClosing(WindowEvent event) {
                        app.dispose();
                        frame.dispose();
                    }
                });
                frame.setVisible(true);
            }
        });
    }
}
