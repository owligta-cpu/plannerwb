import java.awt.BorderLayout;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.geom.CubicCurve2D;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.swing.Box;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

/**
 * Визуальный планнер на Java.
 * - Память: сохранение/загрузка в файл planner_memory.dat
 * - Мгновенное меню добавления текста при создании блока
 * - ИИ: составит план по запросу и сам создаст блоки на холсте
 *
 * Сборка:   javac PlannerApp.java
 * Запуск:   java PlannerApp
 */
public class PlannerApp extends JFrame {
    private static final long serialVersionUID = 1L;

    /* ---------------- ИИ / API ---------------- */
    private static final String AI_API_KEY = "sk-decdd350d00b475595557a5823673973";
    private static final String AI_API_URL = "https://api.openai.com/v1/chat/completions";

    /* ---------------- Память ---------------- */
    private static final String MEMORY_FILE = "planner_memory.dat";

    /* ---------------- UI ---------------- */
    private CanvasPanel canvas;
    private JLabel statusLabel;

    /* ---------------- Состояние ---------------- */
    private final List<Block> blocks = new ArrayList<>();
    private final List<Connection> connections = new ArrayList<>();
    private int nextId = 1;

    /* ---------------- Взаимодействие ---------------- */
    private Block dragged = null;
    private Point dragOffset = null;
    private Block selected = null;

    public PlannerApp() {
        super("Визуальный планнер — Java + ИИ");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1300, 850);
        setLocationRelativeTo(null);

        /* ----- Верхняя панель ----- */
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        top.setBackground(new Color(18, 30, 55));
        top.setBorder(new EmptyBorder(8, 12, 8, 12));

        JButton btnAdd = styleBtn(new JButton("Добавить блок"));
        JButton btnAI = styleBtn(new JButton("ИИ — составить план"));
        JButton btnSave = styleBtn(new JButton("Сохранить"));
        JButton btnLoad = styleBtn(new JButton("Загрузить"));
        JButton btnClear = styleBtn(new JButton("Очистить всё"));

        statusLabel = new JLabel("Готово. Блоков: 0");
        statusLabel.setForeground(Color.WHITE);
        statusLabel.setFont(statusLabel.getFont().deriveFont(13f));

        top.add(btnAdd);
        top.add(btnAI);
        top.add(Box.createRigidArea(new Dimension(10, 0)));
        top.add(new JSeparator(SwingConstants.VERTICAL));
        top.add(Box.createRigidArea(new Dimension(8, 0)));
        top.add(btnSave);
        top.add(btnLoad);
        top.add(btnClear);
        top.add(Box.createHorizontalGlue());
        top.add(statusLabel);

        add(top, BorderLayout.NORTH);

        canvas = new CanvasPanel();
        add(canvas, BorderLayout.CENTER);

        /* ----- Слушатели ----- */
        btnAdd.addActionListener(e -> promptAndAddBlock(canvas.getWidth() / 2 - 130, canvas.getHeight() / 2 - 36));

        btnAI.addActionListener(e -> openAIDialog());

        btnSave.addActionListener(e -> saveMemory());
        btnLoad.addActionListener(e -> loadMemory());
        btnClear.addActionListener(e -> {
            blocks.clear();
            connections.clear();
            nextId = 1;
            selected = null;
            canvas.repaint();
            updateStatus();
        });

        /* Загрузить память при старте */
        loadMemory();

        setVisible(true);
    }

    private JButton styleBtn(JButton b) {
        b.setFocusPainted(false);
        b.setBackground(new Color(45, 110, 230));
        b.setForeground(Color.WHITE);
        b.setFont(b.getFont().deriveFont(Font.BOLD, 13f));
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(70, 130, 240), 1),
                new EmptyBorder(4, 12, 4, 12)));
        b.setCursor(new Cursor(Cursor.HAND_CURSOR));
        return b;
    }

    /* ---------------- Блоки ---------------- */

    /** Создать блок с текстом, сразу после ввода (мгновенное меню) */
    private void promptAndAddBlock(int x, int y) {
        String text = JOptionPane.showInputDialog(canvas,
                "Введите текст блока:",
                "Новый блок",
                JOptionPane.PLAIN_MESSAGE);
        if (text == null) return; // отмена
        text = text.trim();
        if (text.isEmpty()) text = "Новый блок";
        addBlockAt(x, y, text);
    }

    private Block addBlockAt(int x, int y, String text) {
        Block b = new Block(nextId++, text, x, y);
        blocks.add(b);

        // авто-соединение с ближайшим существующим блоком
        Block target = chooseTarget(b);
        if (target != null) {
            connections.add(new Connection(String.valueOf(b.id), String.valueOf(target.id)));
        }

        selected = b;
        canvas.repaint();
        updateStatus();
        scheduleSave();
        return b;
    }

    /** ИИ создаёт блоки по запросу */
    private void createAIGeneratedBlocks(List<String> steps) {
        if (steps == null || steps.isEmpty()) return;
        int startX = 60;
        int startY = 60;
        int bw = 320, bh = 110, gap = 30;
        List<String> createdIds = new ArrayList<>();
        for (String step : steps) {
            String t = step.trim();
            if (t.isEmpty()) continue;
            // убрать ведущую нумерацию "1. " или "- "
            t = t.replaceFirst("^\\s*\\d+[.)]\\s*", "").trim();
            t = t.replaceFirst("^\\s*[-–•]\\s*", "").trim();
            if (t.isEmpty()) continue;
            Block b = new Block(nextId++, t, startX, startY);
            b.w = bw;
            b.h = bh;
            b.expanded = true;
            blocks.add(b);
            createdIds.add(String.valueOf(b.id));
            startY += bh + gap;
        }
        // соединить шаги цепочкой
        for (int i = 1; i < createdIds.size(); i++) {
            connections.add(new Connection(createdIds.get(i - 1), createdIds.get(i)));
        }
        selected = null;
        canvas.repaint();
        updateStatus();
        scheduleSave();
        JOptionPane.showMessageDialog(canvas,
                "ИИ составил план: создано блоков — " + createdIds.size(),
                "Готово", JOptionPane.INFORMATION_MESSAGE);
    }

    private Block chooseTarget(Block b) {
        Block best = null;
        double bestDist = Double.MAX_VALUE;
        for (Block c : blocks) {
            if (c.id == b.id) continue;
            double d = Math.hypot(b.x - c.x, b.y - c.y);
            if (d < bestDist) {
                bestDist = d;
                best = c;
            }
        }
        return best;
    }

    private void removeBlock(Block b) {
        blocks.remove(b);
        connections.removeIf(c -> c.fromId.equals(String.valueOf(b.id))
                || c.toId.equals(String.valueOf(b.id)));
        if (selected == b) selected = null;
        canvas.repaint();
        updateStatus();
        scheduleSave();
    }

    private void editBlock(Block b) {
        String next = JOptionPane.showInputDialog(canvas,
                "Изменить текст блока:", b.text, JOptionPane.PLAIN_MESSAGE);
        if (next == null) return;
        b.text = next.trim();
        if (b.text.isEmpty()) b.text = "Блок";
        canvas.repaint();
        updateStatus();
        scheduleSave();
    }

    /* ---------------- Сохранение/загрузка (память) ---------------- */

    private void scheduleSave() {
        // сохраняем с небольшой задержкой, чтобы не писать файл при каждом чихе
        Timer t = new Timer(800, ev -> saveMemory());
        t.setRepeats(false);
        t.start();
    }

    private void saveMemory() {
        try (BufferedWriter w = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(MEMORY_FILE), StandardCharsets.UTF_8))) {
            w.write("V1");
            w.newLine();
            w.write(String.valueOf(nextId));
            w.newLine();
            for (Block b : blocks) {
                String enc = Base64.getEncoder().encodeToString(b.text.getBytes(StandardCharsets.UTF_8));
                w.write("B|" + b.id + "|" + b.x + "|" + b.y + "|" + b.w + "|" + b.h
                        + "|" + (b.expanded ? 1 : 0) + "|" + enc);
                w.newLine();
            }
            for (Connection c : connections) {
                w.write("C|" + c.fromId + "|" + c.toId);
                w.newLine();
            }
            setStatus("Сохранено в " + MEMORY_FILE);
        } catch (IOException ex) {
            setStatus("Ошибка сохранения: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    @SuppressWarnings("unchecked")
    private void loadMemory() {
        File f = new File(MEMORY_FILE);
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            blocks.clear();
            connections.clear();
            int maxId = 0;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                if (line.equals("V1")) continue;
                if (line.matches("\\d+")) {
                    int v = Integer.parseInt(line.trim());
                    if (v > maxId) maxId = v;
                    continue;
                }
                String[] parts = line.split("\\|", -1);
                if (parts[0].equals("B") && parts.length >= 7) {
                    int id = Integer.parseInt(parts[1]);
                    int x = Integer.parseInt(parts[2]);
                    int y = Integer.parseInt(parts[3]);
                    int w = Integer.parseInt(parts[4]);
                    int h = Integer.parseInt(parts[5]);
                    boolean exp = parts[6].equals("1");
                    String text = new String(Base64.getDecoder().decode(parts[7]), StandardCharsets.UTF_8);
                    Block b = new Block(id, text, x, y);
                    b.w = w;
                    b.h = h;
                    b.expanded = exp;
                    blocks.add(b);
                    if (id > maxId) maxId = id;
                } else if (parts[0].equals("C") && parts.length >= 3) {
                    connections.add(new Connection(parts[1], parts[2]));
                }
            }
            nextId = maxId + 1;
            canvas.repaint();
            updateStatus();
            setStatus("Загружено из " + MEMORY_FILE + " (блоков: " + blocks.size() + ")");
        } catch (IOException ex) {
            setStatus("Ошибка загрузки: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    /* ---------------- ИИ ---------------- */

    private void openAIDialog() {
        JTextArea area = new JTextArea(6, 40);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setText("Напиши цель или задачу, а ИИ составит план и создаст блоки.\n\nПример: \"Подготовиться к сессии за 2 недели\"");
        JScrollPane sp = new JScrollPane(area);
        sp.setPreferredSize(new Dimension(520, 300));

        Object[] opts = {"Составить план", "Отмена"};
        int res = JOptionPane.showOptionDialog(canvas, sp, "ИИ-планировщик",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null, opts, opts[0]);
        if (res != JOptionPane.OK_OPTION) return;

        String goal = area.getText().trim();
        if (goal.isEmpty()) {
            JOptionPane.showMessageDialog(canvas, "Введите цель для планирования.", "Внимание", JOptionPane.WARNING_MESSAGE);
            return;
        }

        setStatus("ИИ думает...");
        new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() throws Exception {
                String answer = callAI(goal);
                publish(answer);
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                String answer = chunks.get(chunks.size() - 1);
                List<String> steps = parseSteps(answer);
                createAIGeneratedBlocks(steps);
                setStatus("План создан ИИ (" + steps.size() + " шагов)");
            }
        }.execute();
    }

    /** Вызов OpenAI Chat Completions */
    private String callAI(String goal) throws Exception {
        URL url = new URL(AI_API_URL);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + AI_API_KEY);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setDoOutput(true);

        String json = "{\n"
                + "  \"model\": \"gpt-3.5-turbo\",\n"
                + "  \"messages\": [\n"
                + "    {\"role\": \"system\", \"content\": \"Ты опытный помощник по планированию. Разбей цель пользователя на конкретные шаги плана. Выводи каждый шаг отдельной строкой, без нумерации и маркеров, только суть шага. Не добавляй вступительных и заключительных фраз.\"},\n"
                + "    {\"role\": \"user\", \"content\": \"Цель: " + escapeJson(goal) + "\"}\n"
                + "  ],\n"
                + "  \"temperature\": 0.7,\n"
                + "  \"max_tokens\": 1000\n"
                + "}";

        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }

        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String l;
            while ((l = br.readLine()) != null) sb.append(l);
        }
        String body = sb.toString();
        if (code >= 400) throw new RuntimeException("Ошибка API " + code + ": " + body);

        // вытащить content ответа ассистента
        int roleIdx = body.indexOf("\"role\":\"assistant\"");
        if (roleIdx < 0) roleIdx = body.indexOf("\"role\": \"assistant\"");
        int contentIdx = body.indexOf("\"content\"", roleIdx);
        if (contentIdx < 0) throw new RuntimeException("Не удалось распознать ответ ИИ: " + body);
        String content = extractJsonString(body, contentIdx);
        if (content == null) throw new RuntimeException("Пустой ответ ИИ");
        return content;
    }

    private String extractJsonString(String json, int keyIdx) {
        int colon = json.indexOf(':', keyIdx);
        if (colon < 0) return null;
        int p = colon + 1;
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        if (p >= json.length() || json.charAt(p) != '"') return null;
        StringBuilder sb = new StringBuilder();
        p++;
        while (p < json.length()) {
            char c = json.charAt(p++);
            if (c == '\\') {
                if (p < json.length()) {
                    char e = json.charAt(p++);
                    switch (e) {
                        case 'n': sb.append('\n'); break;
                        case 't': sb.append('\t'); break;
                        case 'r': sb.append('\r'); break;
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        default: sb.append(e);
                    }
                }
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    private String escapeJson(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private List<String> parseSteps(String answer) {
        List<String> steps = new ArrayList<>();
        if (answer == null) return steps;
        for (String raw : answer.split("\\r?\\n")) {
            String t = raw.trim();
            if (t.isEmpty()) continue;
            t = t.replaceFirst("^\\s*\\d+[.)]\\s*", "").trim();
            t = t.replaceFirst("^\\s*[-–•]\\s*", "").trim();
            if (!t.isEmpty()) steps.add(t);
        }
        return steps;
    }

    /* ---------------- Вспомогательное ---------------- */

    private void updateStatus() {
        statusLabel.setText("Готово. Блоков: " + blocks.size() + "  Связей: " + connections.size());
    }

    private void setStatus(String msg) {
        statusLabel.setText(msg);
        statusLabel.setForeground(new Color(150, 200, 255));
    }

    /* ---------------- Холст ---------------- */

    private class CanvasPanel extends JPanel {
        private static final long serialVersionUID = 1L;

        CanvasPanel() {
            setBackground(new Color(8, 14, 30));
            setCursor(new Cursor(Cursor.CROSSHAIR_CURSOR));

            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (e.isPopupTrigger()) {
                        handlePopup(e);
                        return;
                    }
                    if (e.getButton() != MouseEvent.BUTTON1) return;
                    Block hit = blockAt(e.getPoint());
                    if (hit != null) {
                        selected = hit;
                        dragged = hit;
                        dragOffset = new Point(e.getX() - hit.x, e.getY() - hit.y);
                        canvas.repaint();
                    } else {
                        selected = null;
                        dragged = null;
                        // мгновенное меню добавления текста
                        promptAndAddBlock(e.getX(), e.getY());
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (e.isPopupTrigger()) { handlePopup(e); return; }
                    dragged = null;
                    dragOffset = null;
                    canvas.repaint();
                }
            });

            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    if (dragged != null && dragOffset != null) {
                        dragged.x = e.getX() - dragOffset.x;
                        dragged.y = e.getY() - dragOffset.y;
                        canvas.repaint();
                        scheduleSave();
                    }
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    setCursor(blockAt(e.getPoint()) != null
                            ? new Cursor(Cursor.HAND_CURSOR)
                            : new Cursor(Cursor.CROSSHAIR_CURSOR));
                }
            });

            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (e.isPopupTrigger()) handlePopup(e);
                }
            });
        }

        private void handlePopup(MouseEvent e) {
            Block hit = blockAt(e.getPoint());
            if (hit == null) return;
            selected = hit;
            JPopupMenu menu = new JPopupMenu();
            JMenuItem edit = new JMenuItem("Изменить текст");
            JMenuItem full = new JMenuItem("Развернуть / Свернуть");
            JMenuItem del = new JMenuItem("Удалить блок");
            edit.addActionListener(a -> editBlock(hit));
            full.addActionListener(a -> { hit.expanded = !hit.expanded; canvas.repaint(); scheduleSave(); });
            del.addActionListener(a -> { removeBlock(hit); });
            menu.add(edit);
            menu.add(full);
            menu.addSeparator();
            menu.add(del);
            menu.show(canvas, e.getX(), e.getY());
        }

        private Block blockAt(Point p) {
            for (int i = blocks.size() - 1; i >= 0; i--) {
                Block b = blocks.get(i);
                Rectangle r = new Rectangle(b.x, b.y, b.w, b.h);
                if (r.contains(p)) return b;
            }
            return null;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            // связи
            g2.setStroke(new BasicStroke(1.6f));
            for (Connection c : connections) {
                Block from = findBlock(Integer.parseInt(c.fromId));
                Block to = findBlock(Integer.parseInt(c.toId));
                if (from == null || to == null) continue;
                Point p1 = new Point(from.x + from.w / 2, from.y + from.h / 2);
                Point p2 = new Point(to.x + to.w / 2, to.y + to.h / 2);
                // кривая
                double dx = p2.x - p1.x, dy = p2.y - p1.y;
                double dist = Math.hypot(dx, dy);
                double curve = Math.max(40, Math.min(160, dist * 0.5));
                Point cp1, cp2;
                if (Math.abs(dx) >= Math.abs(dy)) {
                    double sign = dx >= 0 ? 1 : -1;
                    cp1 = new Point((int)(p1.x + sign * curve), p1.y);
                    cp2 = new Point((int)(p2.x - sign * curve), p2.y);
                } else {
                    double sign = dy >= 0 ? 1 : -1;
                    cp1 = new Point(p1.x, (int)(p1.y + sign * curve));
                    cp2 = new Point(p2.x, (int)(p2.y - sign * curve));
                }
                g2.setColor(new Color(100, 160, 255, 170));
                g2.draw(new CubicCurve2D.Double(p1.x, p1.y, cp1.x, cp1.y, cp2.x, cp2.y, p2.x, p2.y));
            }

            // блоки
            for (Block b : blocks) {
                boolean isSel = (selected == b);
                boolean isDrag = (dragged == b);

                g2.setColor(isSel ? new Color(90, 160, 255, 200)
                        : (isDrag ? new Color(70, 130, 220, 180) : new Color(110, 170, 255, 140)));
                g2.fillRoundRect(b.x, b.y, b.w, b.h, 14, 14);

                g2.setColor(isSel ? Color.WHITE : new Color(200, 220, 255, 220));
                g2.setStroke(new BasicStroke(isSel ? 2.5f : 1.6f));
                g2.drawRoundRect(b.x, b.y, b.w, b.h, 14, 14);

                // текст
                g2.setColor(Color.WHITE);
                g2.setFont(new Font("SansSerif", Font.PLAIN, 14));
                List<String> lines = wrapText(b.text, g2, b.w - 24);
                int maxLines = b.expanded ? 20 : 3;
                int ty = b.y + 22;
                int shown = 0;
                for (String ln : lines) {
                    if (shown >= maxLines) break;
                    g2.drawString(ln, b.x + 12, ty);
                    ty += 20;
                    shown++;
                }
                if (lines.size() > maxLines) {
                    g2.setColor(new Color(160, 180, 210));
                    g2.drawString("…", b.x + 12, ty);
                }

                // признак связи/ID
                g2.setColor(new Color(140, 180, 230, 150));
                g2.setFont(new Font("SansSerif", Font.PLAIN, 11));
                g2.drawString("#" + b.id, b.x + 6, b.y + b.h - 8);
            }
        }

        private List<String> wrapText(String text, Graphics2D g2, int maxWidth) {
            List<String> result = new ArrayList<>();
            if (text == null || text.isEmpty()) {
                result.add("");
                return result;
            }
            String[] paragraphs = text.split("\\n");
            for (String para : paragraphs) {
                if (para.isEmpty()) {
                    result.add("");
                    continue;
                }
                String[] words = para.split(" ");
                StringBuilder cur = new StringBuilder();
                for (String w : words) {
                    String trial = (cur.length() == 0 ? w : cur + " " + w);
                    if (g2.getFontMetrics().stringWidth(trial) > maxWidth && cur.length() > 0) {
                        result.add(cur.toString());
                        cur = new StringBuilder(w);
                    } else {
                        cur = new StringBuilder(trial);
                    }
                }
                result.add(cur.toString());
            }
            return result;
        }

        private Block findBlock(int id) {
            for (Block b : blocks) if (b.id == id) return b;
            return null;
        }
    }

    /* ---------------- Модели данных ---------------- */

    static class Block {
        int id;
        String text;
        int x, y;
        int w = 260, h = 72;
        boolean expanded = false;

        Block(int id, String text, int x, int y) {
            this.id = id;
            this.text = text == null ? "" : text;
            this.x = x;
            this.y = y;
        }
    }

    static class Connection {
        String fromId, toId;
        Connection(String fromId, String toId) {
            this.fromId = fromId;
            this.toId = toId;
        }
    }

    /* ---------------- Точка входа ---------------- */

    public static void main(String[] args) {
        SwingUtilities.invokeLater(PlannerApp::new);
    }
}
