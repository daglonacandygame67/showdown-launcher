package net.showdown.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** The Showdown SMP launcher window. */
public final class Main {
    static final String VERSION = "1.2.1";
    static final String SITE = System.getProperty("showdown.site", "https://github.com/daglonacandygame67/showdown-launcher");
    static final String PACK_URL = System.getProperty("showdown.pack", "https://raw.githubusercontent.com/daglonacandygame67/showdown-launcher/main/pack.json");

    private static final Color BG1 = new Color(0x120b0e), BG2 = new Color(0x6a1418), CARD = new Color(255, 255, 255, 22),
            INK = new Color(0xf3f6fb), SOFT = new Color(0xd9c3a5), GOLD = new Color(0xffd84a), GREEN = new Color(0x3cb043),
            GREEN_HI = new Color(0x4fcf57), RED = new Color(0xff7b7b);

    private final Path cfgFile = Game.LIB.resolve("launcher.json");
    private Map<String, Object> cfg = new LinkedHashMap<>();
    private Map<String, Object> pack;
    private Auth.Account account;

    private JFrame frame;
    private JLabel status, serverLabel, accountLabel, ramLabel;
    private JButton play, signIn;
    private JProgressBar bar;
    private JComboBox<String> graphics;
    private JSlider ram;
    private JEditorPane news;
    private volatile boolean busy;

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) {}
        SwingUtilities.invokeLater(() -> new Main().show());
    }

    // ============================================================================================ UI
    private void show() {
        loadConfig();
        frame = new JFrame("Showdown SMP Launcher");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        Image icon = image("icon.png");
        if (icon != null) frame.setIconImage(icon);

        JPanel root = new JPanel(new BorderLayout(0, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g;
                g2.setPaint(new GradientPaint(0, 0, BG1, 0, getHeight(), BG2));
                g2.fillRect(0, 0, getWidth(), getHeight());
                // a runway of lights along the bottom
                g2.setColor(new Color(255, 216, 74, 60));
                for (int x = 20; x < getWidth(); x += 46) g2.fillOval(x, getHeight() - 14, 6, 6);
            }
        };
        root.setBorder(new EmptyBorder(22, 26, 24, 26));
        frame.setContentPane(root);

        // ---- header
        JPanel head = transparent(new BorderLayout(14, 0));
        if (icon != null) head.add(new JLabel(new ImageIcon(icon.getScaledInstance(56, 56, Image.SCALE_SMOOTH))), BorderLayout.WEST);
        JPanel titles = transparent(new GridLayout(2, 1));
        titles.add(label("Showdown SMP", 30f, Font.BOLD, INK));
        serverLabel = label("Checking the server...", 14f, Font.PLAIN, SOFT);
        titles.add(serverLabel);
        head.add(titles, BorderLayout.CENTER);
        JLabel ver = label("Launcher " + VERSION, 12f, Font.PLAIN, SOFT);
        ver.setVerticalAlignment(SwingConstants.TOP);
        head.add(ver, BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        // ---- news (left)
        news = new JEditorPane("text/html", "<p>Loading news...</p>");
        news.setEditable(false);
        news.setOpaque(false);
        news.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        news.setFont(news.getFont().deriveFont(14f));
        news.setForeground(INK);
        news.addHyperlinkListener(e -> { if (e.getEventType() == javax.swing.event.HyperlinkEvent.EventType.ACTIVATED) browse(e.getURL().toString()); });
        JScrollPane ns = new JScrollPane(news);
        ns.setOpaque(false); ns.getViewport().setOpaque(false); ns.setBorder(null);
        JPanel newsCard = card(new BorderLayout());
        newsCard.add(label("What's new", 16f, Font.BOLD, GOLD), BorderLayout.NORTH);
        newsCard.add(ns, BorderLayout.CENTER);

        // ---- controls (right)
        JPanel side = card(new GridBagLayout());
        side.setPreferredSize(new Dimension(330, 10));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1; c.insets = new Insets(0, 0, 6, 0);
        side.add(label("Account", 13f, Font.BOLD, GOLD), c);
        accountLabel = label("", 14f, Font.PLAIN, INK);
        side.add(accountLabel, c);
        signIn = button("Sign in with Microsoft", new Color(0x2f6fd1), new Color(0x3d82ea));
        signIn.addActionListener(e -> { if (account != null) signOut(); else signInAsync(null); });
        c.insets = new Insets(0, 0, 18, 0);
        side.add(signIn, c);

        c.insets = new Insets(0, 0, 6, 0);
        side.add(label("Graphics", 13f, Font.BOLD, GOLD), c);
        graphics = new JComboBox<>(new String[]{"Full: shaders + far view distance", "Lite: faster, for older PCs"});
        graphics.setSelectedIndex(Json.bool(cfg.get("lite")) ? 1 : 0);
        graphics.addActionListener(e -> { cfg.put("lite", graphics.getSelectedIndex() == 1); saveConfig(); });
        c.insets = new Insets(0, 0, 18, 0);
        side.add(graphics, c);

        c.insets = new Insets(0, 0, 6, 0);
        ramLabel = label("", 13f, Font.BOLD, GOLD);
        side.add(ramLabel, c);
        long sys = systemRamGb();
        int maxRam = (int) Math.max(4, Math.min(16, sys - 2));
        ram = new JSlider(2, maxRam, (int) Math.max(2, Math.min(maxRam, cfg.containsKey("ram") ? Json.num(cfg.get("ram")) : Math.min(6, sys / 2))));
        ram.setOpaque(false);
        ram.addChangeListener(e -> { ramText(); if (!ram.getValueIsAdjusting()) { cfg.put("ram", (double) ram.getValue()); saveConfig(); } });
        ramText();
        c.insets = new Insets(0, 0, 18, 0);
        side.add(ram, c);

        c.weighty = 1; side.add(Box.createVerticalGlue(), c); c.weighty = 0;
        play = button("PLAY", GREEN, GREEN_HI);
        play.setFont(play.getFont().deriveFont(Font.BOLD, 24f));
        play.setPreferredSize(new Dimension(10, 62));
        play.addActionListener(e -> playAsync());
        c.insets = new Insets(0, 0, 8, 0);
        side.add(play, c);
        JButton myMods = link("My mods");
        myMods.addActionListener(e -> myModsDialog());
        c.insets = new Insets(0, 0, 2, 0);
        side.add(myMods, c);
        JButton folder = link("Open game folder");
        folder.addActionListener(e -> { try { Files.createDirectories(Game.HOME); Desktop.getDesktop().open(Game.HOME.toFile()); } catch (Exception ignored) {} });
        c.insets = new Insets(0, 0, 0, 0);
        side.add(folder, c);

        JPanel middle = transparent(new BorderLayout(18, 0));
        middle.setBorder(new EmptyBorder(18, 0, 16, 0));
        middle.add(newsCard, BorderLayout.CENTER);
        middle.add(side, BorderLayout.EAST);
        root.add(middle, BorderLayout.CENTER);

        // ---- bottom: progress
        JPanel foot = transparent(new BorderLayout(0, 6));
        status = label("Ready.", 13f, Font.PLAIN, SOFT);
        bar = new JProgressBar(0, 1000);
        bar.setPreferredSize(new Dimension(10, 10));
        bar.setForeground(GOLD);
        bar.setBackground(new Color(255, 255, 255, 30));
        bar.setBorderPainted(false);
        foot.add(status, BorderLayout.NORTH);
        foot.add(bar, BorderLayout.SOUTH);
        root.add(foot, BorderLayout.SOUTH);

        frame.setSize(940, 600);
        frame.setMinimumSize(new Dimension(780, 520));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        refreshAccount();
        loadPackAsync();
    }

    private void ramText() { ramLabel.setText("Memory for Minecraft: " + ram.getValue() + " GB"); }

    private void refreshAccount() {
        if (account != null) { accountLabel.setText("Signed in as " + account.name); signIn.setText("Sign out"); }
        else { accountLabel.setText("Not signed in"); signIn.setText("Sign in with Microsoft"); }
    }

    // ============================================================================================ pack + news + server
    private void loadPackAsync() {
        new Thread(() -> {
            try {
                Object p = Net.getJson(PACK_URL + "?t=" + System.currentTimeMillis() / 60000);
                pack = Json.obj(p);
                Files.createDirectories(Game.LIB);
                Files.writeString(Game.LIB.resolve("pack-cache.json"), Json.write(pack));
            } catch (Exception e) {
                try { pack = Json.obj(Json.parse(Files.readString(Game.LIB.resolve("pack-cache.json")))); }
                catch (Exception e2) { ui(() -> setStatus("Can't reach " + SITE + " - check your internet connection.", true)); }
            }
            if (pack == null) return;
            ui(() -> {
                news.setText(newsHtml());
                news.setCaretPosition(0);
                String latest = Json.str(pack.get("launcherVersion"));
                if (latest != null && newer(latest, VERSION))
                    setStatus(pack.get("launcherJar") != null ? "Launcher " + latest + " is ready - it starts next time you open the launcher."
                            : "A new launcher (" + latest + ") is available at " + SITE + " - this one still works.", false);
            });
            pingLoop();
        }, "pack").start();
    }

    private String newsHtml() {
        StringBuilder b = new StringBuilder("<html><body style='font-family:Segoe UI,sans-serif;font-size:13px;color:#f3f6fb'>");
        for (Object n : Json.arr(pack.get("news"))) {
            b.append("<p style='margin:0 0 4px 0'><b style='color:#ffd84a'>").append(esc(Json.str(Json.path(n, "title"))))
                    .append("</b> <span style='color:#d9c3a5'>").append(esc(Json.str(Json.path(n, "date")))).append("</span></p>")
                    .append("<p style='margin:0 0 14px 0'>").append(esc(Json.str(Json.path(n, "text")))).append("</p>");
        }
        b.append("<p style='color:#d9c3a5'>Website: <a style='color:#ffd84a' href='").append(SITE).append("'>").append(SITE.replace("https://", ""))
                .append("</a> &nbsp; Discord: <a style='color:#ffd84a' href='").append(Json.str(pack.getOrDefault("discord", SITE))).append("'>join</a></p>");
        return b.append("</body></html>").toString();
    }

    private void pingLoop() {
        while (true) {
            String addr = Json.str(pack.get("server"));
            String text;
            try {
                Object st = ping(addr);
                long on = Json.num(Json.path(st, "players", "online")), max = Json.num(Json.path(st, "players", "max"));
                text = "<html><span style='color:#4fcf57'>●</span> Online &nbsp;·&nbsp; " + on + " / " + max + " players &nbsp;·&nbsp; " + esc(addr) + "</html>";
            } catch (Exception e) {
                text = "<html><span style='color:#ff7b7b'>●</span> Server offline or restarting &nbsp;·&nbsp; " + esc(addr) + "</html>";
            }
            String t = text;
            ui(() -> serverLabel.setText(t));
            try { Thread.sleep(30_000); } catch (InterruptedException e) { return; }
        }
    }

    /** Minecraft server list ping (status request). */
    static Object ping(String address) throws IOException {
        String host = address; int port = 25565;
        int colon = address.lastIndexOf(':');
        if (colon > 0) { host = address.substring(0, colon); port = Integer.parseInt(address.substring(colon + 1)); }
        else try {          // SRV record, like the game does
            var env = new Hashtable<String, String>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            var attrs = new javax.naming.directory.InitialDirContext(env).getAttributes("_minecraft._tcp." + host, new String[]{"SRV"});
            var srv = attrs.get("SRV");
            if (srv != null) { String[] p = srv.get().toString().split(" "); port = Integer.parseInt(p[2]); host = p[3].replaceAll("\\.$", ""); }
        } catch (Exception ignored) {}
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 5000);
            s.setSoTimeout(5000);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            ByteArrayOutputStream hs = new ByteArrayOutputStream();
            DataOutputStream h = new DataOutputStream(hs);
            varInt(h, 0); varInt(h, -1);
            byte[] hb = host.getBytes(StandardCharsets.UTF_8);
            varInt(h, hb.length); h.write(hb); h.writeShort(port); varInt(h, 1);
            varInt(out, hs.size()); out.write(hs.toByteArray());
            out.writeByte(1); out.writeByte(0);
            DataInputStream in = new DataInputStream(s.getInputStream());
            readVarInt(in); readVarInt(in);
            byte[] js = new byte[readVarInt(in)];
            in.readFully(js);
            return Json.parse(new String(js, StandardCharsets.UTF_8));
        }
    }

    private static void varInt(DataOutputStream o, int v) throws IOException {
        while ((v & ~0x7F) != 0) { o.writeByte((v & 0x7F) | 0x80); v >>>= 7; }
        o.writeByte(v);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int v = 0, n = 0; byte b;
        do { b = in.readByte(); v |= (b & 0x7F) << (7 * n++); if (n > 5) throw new IOException("bad varint"); } while ((b & 0x80) != 0);
        return v;
    }

    // ============================================================================================ sign-in
    private String clientId() { return pack == null ? null : Json.str(pack.get("msClientId")); }

    private void signInAsync(Runnable after) {
        if (busy) return;
        String id = clientId();
        if (id == null || id.isBlank()) {
            JOptionPane.showMessageDialog(frame, "<html>Direct Microsoft sign-in isn't switched on for this launcher yet.<br><br>"
                    + "Just press <b>Play</b>: the launcher installs everything and opens the Minecraft Launcher<br>"
                    + "with a ready-made <b>Showdown SMP</b> installation, where you're already signed in.</html>",
                    "Sign in", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        busy(true);
        JDialog dlg = new JDialog(frame, "Sign in with Microsoft", true);
        boolean[] cancel = {false}, fallback = {false};
        new Thread(() -> {
            try {
                Auth.Account a = Auth.deviceLogin(id, dc -> ui(() -> codeDialog(dlg, dc, cancel)), () -> cancel[0]);
                account = a;
                cfg.put("account", a.toJson());
                saveConfig();
                ui(() -> { dlg.dispose(); refreshAccount(); setStatus("Signed in as " + a.name + ".", false); });
                fallback[0] = true;                               // continue (e.g. with Play) once not busy
            } catch (Auth.AuthError e) {
                ui(() -> {
                    dlg.dispose();
                    if (e.notApproved) {       // carry on through the official Minecraft Launcher instead
                        cfg.put("blockedId", id); cfg.put("blockedAt", (double) System.currentTimeMillis()); saveConfig();
                        setStatus("Direct sign-in isn't approved by Mojang yet - using the Minecraft Launcher instead.", false);
                        fallback[0] = true;
                    } else setStatus(e.getMessage(), true);
                });
            } catch (Exception e) {
                ui(() -> { dlg.dispose(); setStatus("Sign-in failed: " + e.getMessage(), true); });
            } finally { ui(() -> { busy(false); if (fallback[0] && after != null) after.run(); }); }
        }, "signin").start();
    }

    private void codeDialog(JDialog dlg, Map<String, Object> dc, boolean[] cancel) {
        String code = Json.str(dc.get("user_code")), uri = Json.str(dc.get("verification_uri"));
        try { Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(code), null); } catch (Exception ignored) {}
        JPanel p = new JPanel(new GridLayout(0, 1, 0, 8));
        p.setBorder(new EmptyBorder(18, 22, 18, 22));
        p.add(new JLabel("<html>1. Open <b>" + uri + "</b> (the button below does that).<br>2. Enter this code (it's already copied):</html>"));
        JLabel big = new JLabel(code, SwingConstants.CENTER);
        big.setFont(new Font(Font.MONOSPACED, Font.BOLD, 34));
        p.add(big);
        p.add(new JLabel("<html>3. Sign in with the Microsoft account that owns Minecraft.<br>This window closes by itself when you're done.</html>"));
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton open = new JButton("Open the sign-in page");
        open.addActionListener(e -> browse(uri));
        JButton cancelB = new JButton("Cancel");
        cancelB.addActionListener(e -> { cancel[0] = true; dlg.dispose(); });
        btns.add(cancelB); btns.add(open);
        p.add(btns);
        dlg.setContentPane(p);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        browse(uri);
        SwingUtilities.invokeLater(() -> { if (!cancel[0]) dlg.setVisible(true); });
    }

    private void signOut() {
        account = null;
        cfg.remove("account");
        saveConfig();
        refreshAccount();
        setStatus("Signed out.", false);
    }

    // ============================================================================================ play
    private void playAsync() {
        if (busy) return;
        if (pack == null) { setStatus("Still loading the pack from " + SITE + "...", true); return; }
        // "not approved yet" from Mojang: use the official launcher, and try direct sign-in again every 12 hours
        boolean blocked = clientId() != null && clientId().equals(Json.str(cfg.get("blockedId")))
                && System.currentTimeMillis() - Json.num(cfg.get("blockedAt")) < 12 * 3600_000L;
        boolean direct = clientId() != null && !clientId().isBlank() && !blocked;
        if (direct && account == null) { signInAsync(this::playAsync); return; }
        busy(true);
        boolean lite = graphics.getSelectedIndex() == 1;
        int ramGb = ram.getValue();
        new Thread(() -> {
            try {
                Game g = new Game(pack, lite, (t, f) -> ui(() -> progress(t, f)));
                g.installPack();
                if (direct) {
                    ui(() -> progress("Checking your sign-in", -1));
                    Auth.Account a;
                    try { a = Auth.refresh(clientId(), account); }
                    catch (Auth.AuthError e) {
                        account = null; cfg.remove("account"); saveConfig();
                        ui(() -> { refreshAccount(); setStatus(e.getMessage(), true); });
                        return;
                    }
                    account = a; cfg.put("account", a.toJson()); saveConfig();
                    g.installGame();
                    ui(() -> progress("Starting Minecraft...", -1));
                    Process proc = g.launch(a, ramGb, Json.str(pack.get("server")), clientId());
                    ui(() -> { frame.setState(Frame.ICONIFIED); setStatus("Minecraft is running. Have a good flight!", false); bar.setIndeterminate(false); bar.setValue(1000); });
                    int code = proc.waitFor();
                    ui(() -> { frame.setState(Frame.NORMAL); if (code != 0) setStatus("Minecraft closed with an error (" + code + "). The log is in the game folder, logs\\launcher-game-output.log.", true); else setStatus("Ready.", false); });
                } else {
                    g.installOfficialProfile(ramGb);
                    boolean opened = Game.openOfficialLauncher();
                    ui(() -> {
                        bar.setIndeterminate(false); bar.setValue(1000);
                        setStatus(opened ? "Done! In the Minecraft Launcher pick the \"Showdown SMP\" installation and press Play."
                                : "Done! Open the Minecraft Launcher, pick \"Showdown SMP\" and press Play.", false);
                        JOptionPane.showMessageDialog(frame, "<html><b>Showdown SMP is installed.</b><br><br>In the Minecraft Launcher, pick the <b>Showdown SMP</b> installation<br>"
                                + "(next to the Play button) and press <b>Play</b>. The server is already in your Multiplayer list.<br><br>"
                                + "Next time, press Play here first so your mods stay up to date.</html>", "Ready to fly", JOptionPane.INFORMATION_MESSAGE);
                    });
                }
            } catch (Game.MissingDownloads e) {
                ui(() -> { setStatus("Two mods need a quick download from their own page - see the window.", false); manualDialog(e.files); });
            } catch (Exception e) {
                ui(() -> setStatus("Something went wrong: " + e.getMessage(), true));
            } finally { ui(() -> busy(false)); }
        }, "play").start();
    }

    /** Mods the launcher may not download itself: one button each to open the mod's page; the files are picked up from
     *  Downloads automatically and Play carries on by itself. */
    private void manualDialog(List<Map<String, Object>> files) {
        JDialog d = new JDialog(frame, "A couple of mods to download", false);
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(new EmptyBorder(16, 18, 16, 18));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridwidth = 3; c.anchor = GridBagConstraints.WEST; c.insets = new Insets(0, 0, 12, 0);
        p.add(new JLabel("<html>These mods' authors only allow downloads from their own page.<br>Click <b>Download</b>, then on the page press the download button for the file named below.<br>"
                + "Leave it in your <b>Downloads</b> folder: the launcher finds it and carries on by itself.</html>"), c);
        c.gridwidth = 1; c.insets = new Insets(4, 0, 4, 12);
        List<JLabel> marks = new ArrayList<>();
        int row = 1;
        for (Map<String, Object> f : files) {
            c.gridy = row++;
            c.gridx = 0; p.add(new JLabel("<html><b>" + esc(Json.str(f.get("name"))) + "</b><br><span style='color:gray'>" + esc(Json.str(f.get("fileName"))) + "</span></html>"), c);
            JButton b = new JButton("Download");
            b.addActionListener(e -> browse(Json.str(f.get("page"))));
            c.gridx = 1; p.add(b, c);
            JLabel m = new JLabel("waiting...");
            marks.add(m);
            c.gridx = 2; p.add(m, c);
        }
        d.setContentPane(p); d.pack(); d.setLocationRelativeTo(frame); d.setVisible(true);
        javax.swing.Timer t = new javax.swing.Timer(2000, null);
        t.addActionListener(e -> new Thread(() -> {
            int ok = 0;
            for (int i = 0; i < files.size(); i++) {
                Map<String, Object> f = files.get(i);
                boolean found = Game.findDownload(Json.str(f.get("sha1")), Json.num(f.get("size"))) != null;
                if (found) ok++;
                JLabel m = marks.get(i);
                ui(() -> { m.setText(found ? "found ✓" : "waiting..."); m.setForeground(found ? new Color(0x2e8b3a) : Color.GRAY); });
            }
            if (ok == files.size()) ui(() -> { if (t.isRunning()) { t.stop(); d.dispose(); playAsync(); } });
        }).start());
        d.addWindowListener(new WindowAdapter() { @Override public void windowClosed(WindowEvent e) { t.stop(); } });
        t.start();
    }

    /** My mods: the player's own extra mods. Add (file picker or drag and drop), remove, open the folder. Installed on the next Play. */
    void myModsDialog() {
        Path dir = Game.myModsDir();
        try { Files.createDirectories(dir); } catch (IOException ignored) {}
        JDialog d = new JDialog(frame, "My mods", true);
        DefaultListModel<String> model = new DefaultListModel<>();
        Runnable reload = () -> {
            model.clear();
            try (var ds = Files.newDirectoryStream(dir, "*.jar")) { List<String> n = new ArrayList<>(); for (Path p : ds) n.add(p.getFileName().toString()); Collections.sort(n); n.forEach(model::addElement); }
            catch (IOException ignored) {}
        };
        reload.run();
        JList<String> list = new JList<>(model);
        list.setVisibleRowCount(10);
        java.util.function.Consumer<List<File>> add = files -> {
            int n = 0;
            for (File f : files) {
                if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
                try { Files.copy(f.toPath(), dir.resolve(f.getName()), StandardCopyOption.REPLACE_EXISTING); n++; } catch (IOException ignored) {}
            }
            reload.run();
            if (n > 0) setStatus("Added " + n + " mod" + (n > 1 ? "s" : "") + ". They're installed when you press Play.", false);
        };
        list.setTransferHandler(new TransferHandler() {                       // drag .jar files onto the list
            @Override public boolean canImport(TransferSupport s) { return s.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor); }
            @SuppressWarnings("unchecked")
            @Override public boolean importData(TransferSupport s) {
                try { add.accept((List<File>) s.getTransferable().getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor)); return true; }
                catch (Exception e) { return false; }
            }
        });
        JButton addB = new JButton("Add mods...");
        addB.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(Paths.get(System.getProperty("user.home"), "Downloads").toFile());
            fc.setMultiSelectionEnabled(true);
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Mod files (.jar)", "jar"));
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION) add.accept(Arrays.asList(fc.getSelectedFiles()));
        });
        JButton removeB = new JButton("Remove");
        removeB.addActionListener(e -> {
            for (String n : list.getSelectedValuesList()) {
                try { Files.deleteIfExists(dir.resolve(n)); Files.deleteIfExists(Game.HOME.resolve("mods").resolve(n)); } catch (IOException ignored) {}
            }
            reload.run();
        });
        JButton openB = new JButton("Open folder");
        openB.addActionListener(e -> { try { Desktop.getDesktop().open(dir.toFile()); } catch (Exception ignored) {} });
        JButton closeB = new JButton("Done");
        closeB.addActionListener(e -> d.dispose());
        JPanel p = new JPanel(new BorderLayout(0, 10));
        p.setBorder(new EmptyBorder(16, 18, 16, 18));
        p.add(new JLabel("<html><b>Your own mods</b>, added on top of the Showdown pack. Drag .jar files here or press <b>Add mods</b>.<br>"
                + "They must be for <b>Minecraft " + (pack != null ? esc(Json.str(pack.get("mc"))) : "26.1.2") + " NeoForge</b> (Fabric mods often work too).<br>"
                + "<span style='color:gray'>Client mods (minimaps, HUDs, shaders) work anywhere. Mods that add blocks or items only work if the server has them too.</span></html>"), BorderLayout.NORTH);
        p.add(new JScrollPane(list), BorderLayout.CENTER);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.add(openB); btns.add(removeB); btns.add(addB); btns.add(closeB);
        p.add(btns, BorderLayout.SOUTH);
        d.setContentPane(p); d.setSize(620, 420); d.setLocationRelativeTo(frame); d.setVisible(true);
    }

    private void progress(String text, double f) {
        status.setForeground(SOFT);
        status.setText(f >= 0 ? text + "  " + Math.round(f * 100) + "%" : text + "...");
        bar.setIndeterminate(f < 0);
        if (f >= 0) bar.setValue((int) (f * 1000));
    }

    private void setStatus(String s, boolean error) { status.setText(s); status.setForeground(error ? RED : SOFT); }

    private void busy(boolean b) {
        busy = b;
        play.setEnabled(!b); signIn.setEnabled(!b); graphics.setEnabled(!b); ram.setEnabled(!b);
        play.setText(b ? "WORKING..." : "PLAY");
        if (!b) bar.setIndeterminate(false);
    }

    // ============================================================================================ config
    private void loadConfig() {
        try { cfg = Json.obj(Json.parse(Files.readString(cfgFile))); } catch (Exception ignored) {}
        account = Auth.Account.fromJson(cfg.get("account"));
    }

    private synchronized void saveConfig() {
        try { Files.createDirectories(cfgFile.getParent()); Files.writeString(cfgFile, Json.write(cfg)); } catch (IOException ignored) {}
    }

    // ============================================================================================ small helpers
    private static long systemRamGb() {
        try {
            var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            return Math.max(4, Math.round(os.getTotalMemorySize() / 1073741824.0));
        } catch (Throwable t) { return 8; }
    }

    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? Integer.parseInt(x[i].replaceAll("\\D", "0")) : 0, q = i < y.length ? Integer.parseInt(y[i].replaceAll("\\D", "0")) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    private static void ui(Runnable r) { SwingUtilities.invokeLater(r); }
    private static void browse(String u) { try { Desktop.getDesktop().browse(URI.create(u)); } catch (Exception ignored) {} }

    private static Image image(String name) {
        try (InputStream in = Main.class.getResourceAsStream("/" + name)) { return in == null ? null : javax.imageio.ImageIO.read(in); }
        catch (IOException e) { return null; }
    }

    private static JPanel transparent(LayoutManager l) { JPanel p = new JPanel(l); p.setOpaque(false); return p; }

    private static JPanel card(LayoutManager l) {
        JPanel p = new JPanel(l) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(CARD);
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 18, 18));
                g2.dispose();
            }
        };
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(16, 18, 16, 18));
        return p;
    }

    private static JLabel label(String t, float size, int style, Color c) {
        JLabel l = new JLabel(t);
        l.setFont(new Font("Segoe UI", style, Math.round(size)));
        l.setForeground(c);
        return l;
    }

    private static JButton button(String t, Color bg, Color hover) {
        JButton b = new JButton(t) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(!isEnabled() ? new Color(0x5a6b85) : getModel().isRollover() ? hover : bg);
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 12, 12));
                g2.dispose();
                super.paintComponent(g);
            }
        };
        b.setFont(new Font("Segoe UI", Font.BOLD, 15));
        b.setForeground(Color.WHITE);
        b.setContentAreaFilled(false); b.setFocusPainted(false); b.setBorderPainted(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setPreferredSize(new Dimension(10, 42));
        return b;
    }

    private static JButton link(String t) {
        JButton b = new JButton(t);
        b.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        b.setForeground(SOFT);
        b.setContentAreaFilled(false); b.setBorderPainted(false); b.setFocusPainted(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }
}
