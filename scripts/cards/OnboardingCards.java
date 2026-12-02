import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.File;
import java.io.IOException;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * The bot's look (issue #47): its header cards (1200x600 PNGs), profile photo and empty-chat picture. A navy night
 * sky warms to an alpenglow-pink dawn behind a low ridge; headings are cloud grey, accents pink. Each card's title
 * is the question or the point itself, so the card reads on its own. The logo, icons and scenery are all drawn
 * here, so there's no third-party artwork to license.
 *
 * <p>Usage: {@code java -Djava.awt.headless=true OnboardingCards.java <cards-dir> [<brand-dir>] [--logo=a]
 * [--icons=<dir>]}. With a brand dir it also writes the profile photo (avatar.jpg) and the empty-chat picture
 * (description.png); with {@code --icons} the website's favicon.ico and apple-touch-icon.png (issue #60), which
 * belong in {@code src/main/resources/static}. The logo is the mountain dawn; {@code --logo=a} draws the
 * alternative, a bird over a sun rising from the water.
 */
public class OnboardingCards {

    static final int W = 1200, H = 600;

    // Navy night, cloud grey, alpenglow pink (the pink light on mountain peaks at dawn).
    static final Color NAVY_TOP = new Color(0x10172E);
    static final Color NAVY_BOTTOM = new Color(0x1F2A4C);
    static final Color NAVY = new Color(0x1B2440);
    static final Color RIDGE_FAR = new Color(0x27325A);
    static final Color RIDGE_NEAR = new Color(0x303D69);
    static final Color SLOPE_LIT = new Color(0x3C4A7C);
    static final Color SLOPE_SHADE = new Color(0x2B3761);
    static final Color TILE = new Color(0x253052);
    static final Color TRACK = new Color(0x36426A);
    static final Color CLOUD = new Color(0xEEF1F6);
    static final Color CLOUD_MUTED = new Color(0xA9B3C8);
    static final Color ALPENGLOW = new Color(0xF29CB0);
    static final Color ALPENGLOW_SOFT = new Color(0xF7C6D2);
    static final int STEPS = 5;

    static char logo = 'b';

    record Card(String file, String title, String subtitle, int step, String icon) {}

    static final List<Card> CARDS = List.of(
            new Card("welcome", "EarlyBird", "Tech jobs in India, the minute they open", 0, null),
            new Card("step-1-roles", "Which roles?", "Pick every kind of work you want", 1, "briefcase"),
            new Card("step-2-locations", "Where can you work?", "Cities in India, or remote", 2, "pin"),
            new Card("step-3-experience", "How much experience?", "Full-time work so far, not internships", 3, "stairs"),
            new Card("step-4-internships", "Internships too?", "Or full-time jobs only", 4, "cap"),
            new Card("step-5-resume", "Add your resume", "Optional: I keep the skills, never the file", 5, "document"),
            new Card("all-set", "You’re all set", "Alerts are on. New jobs reach you here.", 0, "check"),
            new Card("skills", "Your skills", "Read from your resume, yours to edit", 0, "sparkle"),
            new Card("prefs", "Your preferences", "Roles, places and alerts, all changeable", 0, "sliders"),
            new Card("jobs", "Best matches now", "Open jobs that fit you, best first", 0, "target"),
            new Card("digest", "Evening digest", "Today’s matches, all in one place", 0, "moon"),
            new Card("stats", "Your week", "Alerts and feedback, last 7 days", 0, "bars"),
            new Card("help", "Commands", "Everything EarlyBird can do", 0, "list"));

    /** The welcome card's three promises. */
    static final List<String> PROMISES = List.of("Matched to you", "Within minutes", "Free");

    public static void main(String[] args) throws Exception {
        List<String> paths = new java.util.ArrayList<>();
        File icons = null;
        for (String arg : args) {
            if (arg.startsWith("--logo=")) {
                logo = arg.substring("--logo=".length()).charAt(0);
            } else if (arg.startsWith("--icons=")) {
                icons = new File(arg.substring("--icons=".length()));
            } else {
                paths.add(arg);
            }
        }
        File out = new File(paths.get(0));
        out.mkdirs();
        for (Card c : CARDS) {
            ImageIO.write(render(c), "png", new File(out, c.file() + ".png"));
        }
        System.out.println(CARDS.size() + " cards -> " + out);
        if (paths.size() > 1) { // the bot's profile photo and empty-chat picture (issues #41, #47)
            File brand = new File(paths.get(1));
            brand.mkdirs();
            writeJpeg(avatar(), new File(brand, "avatar.jpg"));
            ImageIO.write(descriptionPicture(), "png", new File(brand, "description.png"));
            System.out.println("profile photo and description picture -> " + brand);
        }
        if (icons != null) { // the website's tab and home-screen icons (issue #60)
            icons.mkdirs();
            java.nio.file.Files.write(new File(icons, "favicon.ico").toPath(),
                    ico(List.of(tabIcon(16), tabIcon(32), tabIcon(48))));
            ImageIO.write(homeScreenIcon(), "png", new File(icons, "apple-touch-icon.png"));
            System.out.println("favicon.ico and apple-touch-icon.png -> " + icons);
        }
    }

    // ------------------------------------------------------------------------------------ website icons

    /**
     * The browser tab's icon (issue #60): the pink sun with the navy bird crossing it, on a navy tile. The peaks are
     * left out, since at 16 px they would only be a smudge.
     */
    static BufferedImage tabIcon(int s) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas(img);
        g.setPaint(new GradientPaint(0, 0, NAVY_TOP, 0, s, NAVY_BOTTOM));
        g.fill(new RoundRectangle2D.Double(0, 0, s, s, 0.44 * s, 0.44 * s));
        double cx = s / 2.0, cy = 0.53 * s, r = 0.33 * s;
        g.setColor(ALPENGLOW);
        g.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        g.setColor(NAVY);
        // At 16 px a bird the sun's width has wings under a pixel thick, so it spans the tile instead.
        g.fill(bird(cx + 0.02 * s, cy - (s <= 16 ? 0.01 : 0.03) * s, (s <= 16 ? 0.80 : 0.58) * s));
        g.dispose();
        return img;
    }

    /**
     * The phone home-screen icon, 180 px: the full mark on the night sky. Phones round the corners themselves. The
     * sky's pink glow is left out: it doubled the file for a blur no one sees at this size.
     */
    static BufferedImage homeScreenIcon() {
        int s = 180;
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas(img);
        g.setPaint(new GradientPaint(0, 0, NAVY_TOP, 0, s, NAVY_BOTTOM));
        g.fillRect(0, 0, s, s);
        drawMark(g, s / 2.0, s / 2.0 + 2, 0.82 * s);
        g.dispose();
        return img;
    }

    /** An .ico file holding each image as a PNG, which every current browser reads. */
    static byte[] ico(List<BufferedImage> images) throws IOException {
        List<byte[]> pngs = new java.util.ArrayList<>();
        for (BufferedImage image : images) {
            java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
            ImageIO.write(image, "png", png);
            pngs.add(png.toByteArray());
        }
        int offset = 6 + 16 * images.size();
        java.nio.ByteBuffer ico = java.nio.ByteBuffer.allocate(offset + pngs.stream().mapToInt(p -> p.length).sum())
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ico.putShort((short) 0).putShort((short) 1).putShort((short) images.size()); // reserved, icon, count
        for (int i = 0; i < images.size(); i++) {
            BufferedImage image = images.get(i);
            ico.put((byte) image.getWidth()).put((byte) image.getHeight()).put((byte) 0).put((byte) 0)
                    .putShort((short) 1).putShort((short) 32).putInt(pngs.get(i).length).putInt(offset);
            offset += pngs.get(i).length;
        }
        pngs.forEach(ico::put);
        return ico.array();
    }

    // ------------------------------------------------------------------------------------ cards

    static BufferedImage render(Card c) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas(img);
        boolean welcome = c.icon() == null;
        dawn(g, W, H, true, !welcome); // the welcome card's logo carries its own sun: one sun per picture
        if (welcome) {
            hero(g, img, W, H);
            g.dispose();
            return img;
        }

        // Brand, top left; the step, top right: on the sky, above the glass.
        drawMark(g, 118, 80, 56);
        g.setColor(CLOUD);
        g.setFont(font(true, 30));
        g.drawString("EarlyBird", 160, 92);
        if (c.step() > 0) {
            String label = "STEP " + c.step() + " OF " + STEPS;
            g.setFont(font(true, 22).deriveFont(java.util.Map.of(java.awt.font.TextAttribute.TRACKING, 0.12)));
            g.setColor(ALPENGLOW);
            g.drawString(label, W - 96 - g.getFontMetrics().stringWidth(label), 91);
        }

        // The content sits on a pane of frosted glass, the rising sun blurred behind it.
        RoundRectangle2D pane = new RoundRectangle2D.Double(64, 136, W - 128, 300, 40, 40);
        glass(g, img, pane);
        int tx = 104, ts = 188, ty = 136 + (300 - 188) / 2;
        g.setColor(new Color(242, 156, 176, 34));
        g.fill(new RoundRectangle2D.Double(tx, ty, ts, ts, 48, 48));
        g.setColor(ALPENGLOW);
        drawIcon(g, c.icon(), tx + ts / 2.0, ty + ts / 2.0);

        // The title is the question or the point; one line under it.
        int x = tx + ts + 48, maxW = W - 104 - x;
        g.setColor(CLOUD);
        g.setFont(fit(g, c.title(), true, 74, maxW));
        g.drawString(c.title(), x, ty + 86);
        g.setColor(CLOUD_MUTED);
        g.setFont(fit(g, c.subtitle(), false, 34, maxW));
        g.drawString(c.subtitle(), x, ty + 138);

        // Progress, for the five setup steps.
        if (c.step() > 0) {
            int gap = 12, h = 10, y = ty + 168;
            double seg = (maxW - gap * (STEPS - 1)) / (double) STEPS;
            for (int i = 0; i < STEPS; i++) {
                g.setColor(i < c.step() ? ALPENGLOW : new Color(255, 255, 255, 34));
                g.fill(new RoundRectangle2D.Double(x + i * (seg + gap), y, seg, h, h, h));
            }
        }
        g.dispose();
        return img;
    }

    /**
     * The welcome composition: the logo with its reflection on the open sky, and beside it, on frosted glass, the
     * name, the promise and its three points.
     */
    static void hero(Graphics2D g, BufferedImage img, int w, int h) {
        String tagline = CARDS.getFirst().subtitle();
        Font title = font(true, 88), line = font(false, 36), chip = font(true, 24);
        int pad = 48, logoBox = (int) (h * 0.42);
        int textW = Math.max(g.getFontMetrics(title).stringWidth("EarlyBird"),
                Math.max(g.getFontMetrics(line).stringWidth(tagline), chipsWidth(g, chip)));
        int paneW = textW + 2 * pad, paneH = 262, gap = 44;
        int left = (w - (logoBox + gap + paneW)) / 2, paneX = left + logoBox + gap, paneY = (h - paneH) / 2 - h / 30;
        drawLogo(g, left + logoBox / 2.0, paneY + paneH / 2.0 - logoBox * 0.12, logoBox);

        glass(g, img, new RoundRectangle2D.Double(paneX, paneY, paneW, paneH, 40, 40));
        int x = paneX + pad;
        g.setColor(CLOUD);
        g.setFont(title);
        g.drawString("EarlyBird", x, paneY + 108);
        g.setColor(CLOUD_MUTED);
        g.setFont(line);
        g.drawString(tagline, x, paneY + 164);
        chips(g, chip, x, paneY + 192);
    }

    static int chipsWidth(Graphics2D g, Font f) {
        int total = 0;
        for (String p : PROMISES) {
            total += g.getFontMetrics(f).stringWidth(p) + 40 + 14;
        }
        return total - 14;
    }

    static void chips(Graphics2D g, Font f, int x, int y) {
        g.setFont(f);
        for (String label : PROMISES) {
            int pw = g.getFontMetrics(f).stringWidth(label) + 40, ph = 46;
            g.setColor(new Color(242, 156, 176, 38));
            g.fill(new RoundRectangle2D.Double(x, y, pw, ph, ph, ph));
            g.setColor(ALPENGLOW);
            g.drawString(label, x + 20, y + 31);
            x += pw + 14;
        }
    }

    /** The bot's profile photo: the logo on the night sky. Telegram shows it as a circle and wants a JPEG. */
    static BufferedImage avatar() {
        int s = 640;
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas(img);
        dawn(g, s, s, false, false);
        // Sized so the scene clears Telegram's circular crop, and centred on its own height, reflection included.
        drawLogo(g, s / 2.0, s / 2.0 - 36, 430);
        g.dispose();
        return img;
    }

    /**
     * The picture above the description in an empty chat with the bot, set in BotFather (Edit Bot → Edit Description
     * Picture), since the Bot API can't set it: the welcome card at 16:9.
     */
    static BufferedImage descriptionPicture() {
        int w = 1280, h = 720;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas(img);
        dawn(g, w, h, true, false); // the logo carries the sun here too
        hero(g, img, w, h);
        g.dispose();
        return img;
    }

    /**
     * Frosted glass over what's already drawn on {@code img}: the scene behind {@code pane} blurred, a faint white
     * veil, a sheen on its upper half, and a hairline edge.
     */
    static void glass(Graphics2D g, BufferedImage img, RoundRectangle2D pane) {
        int radius = 24;
        Rectangle b = pane.getBounds();
        int x0 = Math.max(0, b.x - radius), y0 = Math.max(0, b.y - radius);
        int x1 = Math.min(img.getWidth(), b.x + b.width + radius), y1 = Math.min(img.getHeight(), b.y + b.height + radius);
        BufferedImage behind = new BufferedImage(x1 - x0, y1 - y0, BufferedImage.TYPE_INT_RGB);
        Graphics2D bg = behind.createGraphics();
        bg.drawImage(img.getSubimage(x0, y0, x1 - x0, y1 - y0), 0, 0, null);
        bg.dispose();
        BufferedImage blurred = blur(blur(behind, radius), radius / 2);

        Shape clip = g.getClip();
        g.setClip(pane);
        g.drawImage(blurred, x0, y0, null);
        g.setColor(new Color(16, 23, 46, 70)); // smoked glass: what shows through stays soft behind the text
        g.fill(pane);
        g.setColor(new Color(255, 255, 255, 16));
        g.fill(pane);
        g.setPaint(new GradientPaint(0, b.y, new Color(255, 255, 255, 26), 0, b.y + b.height / 2f,
                new Color(255, 255, 255, 0)));
        g.fill(pane);
        g.setClip(clip);
        g.setColor(new Color(255, 255, 255, 54));
        g.setStroke(new BasicStroke(1.5f));
        g.draw(pane);
    }

    /** A Gaussian blur in two passes; the outer {@code radius} pixels are left as they were. */
    static BufferedImage blur(BufferedImage src, int radius) {
        int size = radius * 2 + 1;
        float[] k = new float[size];
        double sigma = radius / 2.5, sum = 0;
        for (int i = 0; i < size; i++) {
            double x = i - radius;
            k[i] = (float) Math.exp(-x * x / (2 * sigma * sigma));
            sum += k[i];
        }
        for (int i = 0; i < size; i++) {
            k[i] /= (float) sum;
        }
        BufferedImage across = new ConvolveOp(new Kernel(size, 1, k), ConvolveOp.EDGE_NO_OP, null).filter(src, null);
        return new ConvolveOp(new Kernel(1, size, k), ConvolveOp.EDGE_NO_OP, null).filter(across, null);
    }

    // ------------------------------------------------------------------------------------ scenery

    /** A canvas with the quality settings every card uses. */
    static Graphics2D canvas(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    /**
     * Night warming to dawn: navy from top to bottom, a pink glow low on the right, two soft ridges and, with
     * {@code sun}, the sun rising behind them for the glass to blur. Pictures whose logo has its own sun leave it
     * out: one sun per picture.
     */
    static void dawn(Graphics2D g, int w, int h, boolean ridges, boolean sun) {
        g.setPaint(new GradientPaint(0, 0, NAVY_TOP, 0, h, NAVY_BOTTOM));
        g.fillRect(0, 0, w, h);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(w * 0.80, h * 1.02), h * 0.72f,
                new float[] {0f, 0.55f, 1f}, new Color[] {new Color(242, 156, 176, 96), new Color(242, 156, 176, 30),
                        new Color(242, 156, 176, 0)}));
        g.fillRect(0, 0, w, h);
        if (!ridges) {
            return;
        }
        double s = h / 600.0;
        if (sun) {
            // Low in the right corner, so behind the glass it is a glow at the pane's edge, never under its text.
            double sunX = w * 0.90, sunY = h - 100 * s, sunR = 112 * s;
            g.setPaint(new RadialGradientPaint(new Point2D.Double(sunX, sunY), (float) (sunR * 1.9),
                    new float[] {0f, 0.5f, 1f}, new Color[] {new Color(242, 156, 176, 70),
                            new Color(242, 156, 176, 22), new Color(242, 156, 176, 0)}));
            g.fill(new Ellipse2D.Double(sunX - sunR * 1.9, sunY - sunR * 1.9, sunR * 3.8, sunR * 3.8));
            g.setColor(ALPENGLOW);
            g.fill(new Ellipse2D.Double(sunX - sunR, sunY - sunR, 2 * sunR, 2 * sunR));
        }
        g.setColor(RIDGE_FAR);
        g.fill(ridge(w, h, s, new double[][] {{0, 70}, {0.10, 112}, {0.19, 80}, {0.30, 132}, {0.40, 88}, {0.50, 122},
                {0.60, 84}, {0.72, 146}, {0.83, 94}, {0.92, 120}, {1.0, 86}}));
        g.setColor(RIDGE_NEAR);
        g.fill(ridge(w, h, s, new double[][] {{0, 38}, {0.12, 60}, {0.25, 32}, {0.38, 64}, {0.52, 36}, {0.65, 68},
                {0.78, 40}, {0.90, 62}, {1.0, 42}}));
    }

    static Shape ridge(int w, int h, double s, double[][] points) {
        GeneralPath p = new GeneralPath();
        p.moveTo(0, h);
        for (double[] pt : points) {
            p.lineTo(pt[0] * w, h - pt[1] * s);
        }
        p.lineTo(w, h);
        p.closePath();
        return p;
    }

    // ------------------------------------------------------------------------------------ the logo

    /** The full logo, for the profile photo and the welcome pictures: the scene and its reflection in the water. */
    static void drawLogo(Graphics2D g, double cx, double cy, double s) {
        if (logo == 'a') {
            drawBirdOverSun(g, cx, cy, s);
        } else {
            drawMountainLake(g, cx, cy, s);
        }
    }

    /** The compact mark, for small sizes such as the cards' brand row: no reflection, which would only be noise. */
    static void drawMark(Graphics2D g, double cx, double cy, double s) {
        if (logo == 'a') {
            drawBirdOverSun(g, cx, cy, s);
        } else {
            drawMountainDawn(g, cx, cy, s);
        }
    }

    /**
     * The logo: the mountain dawn mirrored in a still lake below, squashed, fading with depth and broken into
     * ripples that drift a little sideways, so it reads as water.
     */
    static void drawMountainLake(Graphics2D g, double cx, double cy, double s) {
        double top = cy - 0.40 * s, base = cy + 0.26 * s, left = cx - 0.62 * s;
        int w = (int) Math.ceil(1.24 * s), h = (int) Math.ceil(base - top);
        int x = (int) Math.round(left), y = (int) Math.round(top), waterline = y + h;
        drawMountainDawn(g, cx, cy, s, true);
        // The water mirrors the peaks and the sun; the bird flies above it, out of the reflection.
        BufferedImage scene = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D sg = canvas(scene);
        sg.translate(-left, -top);
        drawMountainDawn(sg, cx, cy, s, false);
        sg.dispose();

        Shape clip = g.getClip();
        Composite composite = g.getComposite();
        double depth = 0.36 * s, band = 0.050 * s, gap = 0.013 * s, rippleY = waterline + 0.016 * s;
        double[] drift = {0, 0.014, -0.012, 0.016, -0.010, 0.012};
        for (int i = 0; i < drift.length; i++) {
            // Each ripple a little thinner, fainter and narrower than the one above it: water receding.
            double bh = band * (1 - i * 0.12), inset = w * 0.045 * i;
            g.setClip(new Rectangle2D.Double(x + inset, rippleY, w - 2 * inset, bh));
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (0.60 - i * 0.085)));
            int dx = x + (int) Math.round(drift[i] * s);
            // Mirrored: the waterline (the scene's bottom row) maps to the top of the reflection.
            g.drawImage(scene, dx, waterline, dx + w, waterline + (int) Math.round(depth), 0, h, w, 0, null);
            rippleY += bh + gap;
        }
        g.setClip(clip);
        g.setComposite(composite);
        // The water's edge: a fine bright line along the shore.
        g.setColor(new Color(238, 241, 246, 110));
        g.setStroke(new BasicStroke((float) Math.max(1.5, 0.008 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(cx - 0.50 * s, waterline + 0.004 * s, cx + 0.50 * s, waterline + 0.004 * s));
    }

    /** A gull in flight: two wings that taper to their tips, thickest where they meet. */
    static Shape bird(double cx, double cy, double w) {
        GeneralPath p = new GeneralPath();
        p.moveTo(cx - 0.50 * w, cy - 0.04 * w);
        p.quadTo(cx - 0.25 * w, cy - 0.32 * w, cx, cy + 0.02 * w);
        p.quadTo(cx + 0.25 * w, cy - 0.32 * w, cx + 0.50 * w, cy - 0.04 * w);
        p.quadTo(cx + 0.23 * w, cy - 0.17 * w, cx, cy + 0.15 * w);
        p.quadTo(cx - 0.23 * w, cy - 0.17 * w, cx - 0.50 * w, cy - 0.04 * w);
        p.closePath();
        return p;
    }

    /**
     * The logo: a bird crossing the sun as it rises behind two snowy peaks, the snow on their sunward faces lit
     * pink. The sun stops at the range's base, so the mark sits on a straight line.
     */
    static void drawMountainDawn(Graphics2D g, double cx, double cy, double s) {
        drawMountainDawn(g, cx, cy, s, true);
    }

    static void drawMountainDawn(Graphics2D g, double cx, double cy, double s, boolean withBird) {
        double r = 0.33 * s, sunY = cy - 0.02 * s, base = cy + 0.26 * s;
        Area sun = new Area(new Ellipse2D.Double(cx - r, sunY - r, 2 * r, 2 * r));
        sun.intersect(new Area(new Rectangle2D.Double(cx - s, cy - s, 2 * s, base - (cy - s))));
        g.setColor(ALPENGLOW);
        g.fill(sun);

        Area range = new Area(poly(cx, cy, s, new double[][] {
                {-0.56, 0.26}, {-0.36, 0.06}, {-0.29, 0.10}, {-0.10, -0.12}, {0.04, 0.08}, {0.10, 0.05},
                {0.27, -0.06}, {0.56, 0.26}}));
        // Each peak's sunward (left) face, split from its apex by a slightly slanted ridge.
        Area lit = new Area(poly(cx, cy, s, new double[][] {{-1.2, 0.26}, {-0.10, -0.12}, {-0.02, 0.26}}));
        lit.add(new Area(poly(cx, cy, s, new double[][] {{0.0, 0.26}, {0.27, -0.06}, {0.33, 0.26}})));
        // Snow caps the two summits only: a ragged snowline on each, none in the saddle between them.
        Area snowRegion = new Area(poly(cx, cy, s, new double[][] {
                {-0.70, -0.60}, {0.70, -0.60}, {0.70, 0.02}, {0.36, 0.02}, {0.32, 0.035}, {0.28, 0.01},
                {0.24, 0.03}, {0.20, 0.0}, {0.12, -0.03}, {0.03, -0.03}, {-0.02, -0.03}, {-0.05, -0.01},
                {-0.09, -0.04}, {-0.13, -0.015}, {-0.18, -0.04}, {-0.70, -0.04}}));
        Area snow = new Area(range);
        snow.intersect(snowRegion);
        Area slopes = new Area(range);
        slopes.subtract(snow);
        fillSplit(g, slopes, lit, SLOPE_LIT, SLOPE_SHADE);
        fillSplit(g, snow, lit, ALPENGLOW_SOFT, CLOUD);

        if (withBird) {
            g.setColor(NAVY);
            g.fill(bird(cx + 0.03 * s, cy - 0.20 * s, 0.34 * s));
        }
    }

    /**
     * The alternative logo ({@code --logo=a}): a bird crossing the sun as it rises out of the water, its reflection
     * breaking into pink ripples that grow shorter and fainter with depth.
     */
    static void drawBirdOverSun(Graphics2D g, double cx, double cy, double s) {
        double horizon = cy + 0.06 * s, r = 0.34 * s;
        Area sun = new Area(new Ellipse2D.Double(cx - r, horizon + 0.02 * s - r, 2 * r, 2 * r));
        sun.intersect(new Area(new Rectangle2D.Double(cx - s, cy - s, 2 * s, horizon - 0.03 * s - (cy - s))));
        g.setColor(ALPENGLOW);
        g.fill(sun);
        g.setColor(NAVY);
        g.fill(bird(cx + 0.01 * s, horizon - 0.19 * s, 0.38 * s));
        g.setColor(CLOUD);
        g.setStroke(new BasicStroke((float) (0.026 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(cx - 0.47 * s, horizon, cx + 0.47 * s, horizon));
        double[] widths = {0.62, 0.48, 0.34, 0.21, 0.10};
        g.setStroke(new BasicStroke((float) (0.034 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < widths.length; i++) {
            double y = horizon + 0.07 * s + i * 0.062 * s, half = widths[i] / 2 * s, shift = (i % 2 == 0 ? 1 : -1) * 0.012 * s;
            g.setColor(new Color(242, 156, 176, 235 - i * 38));
            g.draw(new Line2D.Double(cx - half + shift, y, cx + half + shift, y));
        }
    }

    /** Fills {@code shape}: the part inside {@code lit} in one colour, the rest in the other. */
    static void fillSplit(Graphics2D g, Area shape, Area lit, Color litColor, Color shadeColor) {
        Area a = new Area(shape);
        a.intersect(lit);
        Area b = new Area(shape);
        b.subtract(lit);
        g.setColor(litColor);
        g.fill(a);
        g.setColor(shadeColor);
        g.fill(b);
    }

    /** A polygon from points given as fractions of {@code s}, relative to the centre. */
    static Shape poly(double cx, double cy, double s, double[][] pts) {
        GeneralPath p = new GeneralPath();
        p.moveTo(cx + pts[0][0] * s, cy + pts[0][1] * s);
        for (int i = 1; i < pts.length; i++) {
            p.lineTo(cx + pts[i][0] * s, cy + pts[i][1] * s);
        }
        p.closePath();
        return p;
    }

    // ------------------------------------------------------------------------------------ helpers

    /** JPEG at high quality: Telegram wants profile photos as JPEG, and recompresses them anyway. */
    static void writeJpeg(BufferedImage img, File file) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.95f);
        file.delete(); // the stream below overwrites in place without truncating
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    static Font font(boolean semibold, int size) {
        return new Font(semibold ? "Segoe UI Semibold" : "Segoe UI", Font.PLAIN, size);
    }

    /** The largest size up to {@code size} at which {@code text} fits {@code maxWidth}. */
    static Font fit(Graphics2D g, String text, boolean semibold, int size, int maxWidth) {
        Font f = font(semibold, size);
        FontMetrics fm = g.getFontMetrics(f);
        while (fm.stringWidth(text) > maxWidth && size > 12) {
            f = font(semibold, --size);
            fm = g.getFontMetrics(f);
        }
        return f;
    }

    static void stroke(Graphics2D g, float w) {
        g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    }

    /** Line icons, drawn in the current colour (alpenglow on the cards). */
    static void drawIcon(Graphics2D g, String icon, double cx, double cy) {
        stroke(g, 10f);
        switch (icon) {
            case "briefcase" -> {
                g.draw(new RoundRectangle2D.Double(cx - 58, cy - 28, 116, 80, 20, 20));
                g.draw(new RoundRectangle2D.Double(cx - 22, cy - 52, 44, 24, 12, 12));
                g.draw(new Line2D.Double(cx - 58, cy + 6, cx + 58, cy + 6));
            }
            case "pin" -> {
                GeneralPath p = new GeneralPath();
                p.moveTo(cx, cy + 64);
                p.curveTo(cx - 28, cy + 28, cx - 49, cy + 4, cx - 49, cy - 19);
                p.curveTo(cx - 49, cy - 49, cx - 26, cy - 66, cx, cy - 66);
                p.curveTo(cx + 26, cy - 66, cx + 49, cy - 49, cx + 49, cy - 19);
                p.curveTo(cx + 49, cy + 4, cx + 28, cy + 28, cx, cy + 64);
                p.closePath();
                g.draw(p);
                g.draw(new Ellipse2D.Double(cx - 16, cy - 35, 32, 32));
            }
            case "stairs" -> {
                GeneralPath p = new GeneralPath();
                p.moveTo(cx - 60, cy + 52);
                p.lineTo(cx - 60, cy + 18);
                p.lineTo(cx - 20, cy + 18);
                p.lineTo(cx - 20, cy - 16);
                p.lineTo(cx + 20, cy - 16);
                p.lineTo(cx + 20, cy - 50);
                p.lineTo(cx + 60, cy - 50);
                g.draw(p);
                g.draw(new Line2D.Double(cx - 60, cy + 52, cx + 60, cy + 52));
            }
            case "cap" -> {
                GeneralPath top = new GeneralPath();
                top.moveTo(cx, cy - 50);
                top.lineTo(cx + 68, cy - 17);
                top.lineTo(cx, cy + 15);
                top.lineTo(cx - 68, cy - 17);
                top.closePath();
                g.draw(top);
                GeneralPath body = new GeneralPath();
                body.moveTo(cx - 38, cy);
                body.lineTo(cx - 38, cy + 32);
                body.curveTo(cx - 38, cy + 50, cx + 38, cy + 50, cx + 38, cy + 32);
                body.lineTo(cx + 38, cy);
                g.draw(body);
                g.draw(new Line2D.Double(cx + 68, cy - 17, cx + 68, cy + 28));
            }
            case "document" -> {
                GeneralPath p = new GeneralPath();
                p.moveTo(cx - 44, cy - 62);
                p.lineTo(cx + 17, cy - 62);
                p.lineTo(cx + 47, cy - 32);
                p.lineTo(cx + 47, cy + 62);
                p.lineTo(cx - 44, cy + 62);
                p.closePath();
                g.draw(p);
                g.draw(new Line2D.Double(cx - 21, cy - 8, cx + 24, cy - 8));
                g.draw(new Line2D.Double(cx - 21, cy + 17, cx + 24, cy + 17));
                g.draw(new Line2D.Double(cx - 21, cy + 42, cx + 5, cy + 42));
            }
            case "check" -> {
                g.draw(new Ellipse2D.Double(cx - 62, cy - 62, 124, 124));
                GeneralPath p = new GeneralPath();
                p.moveTo(cx - 30, cy + 2);
                p.lineTo(cx - 7, cy + 25);
                p.lineTo(cx + 32, cy - 19);
                g.draw(p);
            }
            case "sparkle" -> {
                drawSpark(g, cx - 10, cy + 8, 50);
                drawSpark(g, cx + 44, cy - 44, 19);
            }
            case "sliders" -> {
                double[] ys = {cy - 42, cy, cy + 42};
                double[] knobs = {cx + 22, cx - 24, cx + 8};
                for (int i = 0; i < 3; i++) {
                    g.draw(new Line2D.Double(cx - 60, ys[i], cx + 60, ys[i]));
                    g.setColor(TILE);
                    g.fill(new Ellipse2D.Double(knobs[i] - 14, ys[i] - 14, 28, 28));
                    g.setColor(ALPENGLOW);
                    g.draw(new Ellipse2D.Double(knobs[i] - 14, ys[i] - 14, 28, 28));
                }
            }
            case "target" -> {
                g.draw(new Ellipse2D.Double(cx - 62, cy - 62, 124, 124));
                g.draw(new Ellipse2D.Double(cx - 32, cy - 32, 64, 64));
                g.fill(new Ellipse2D.Double(cx - 9, cy - 9, 18, 18));
            }
            case "moon" -> {
                Area moon = new Area(new Ellipse2D.Double(cx - 60, cy - 56, 116, 116));
                moon.subtract(new Area(new Ellipse2D.Double(cx - 24, cy - 82, 112, 112)));
                g.draw(moon);
                drawSpark(g, cx + 42, cy + 28, 15);
                drawSpark(g, cx + 58, cy - 10, 8);
            }
            case "bars" -> {
                g.draw(new Line2D.Double(cx - 60, cy + 56, cx + 60, cy + 56));
                g.draw(new Line2D.Double(cx - 38, cy + 34, cx - 38, cy + 6));
                g.draw(new Line2D.Double(cx, cy + 34, cx, cy - 44));
                g.draw(new Line2D.Double(cx + 38, cy + 34, cx + 38, cy - 15));
            }
            case "list" -> {
                for (int i = -1; i <= 1; i++) {
                    double y = cy + i * 38;
                    g.fill(new Ellipse2D.Double(cx - 62, y - 8, 16, 16));
                    g.draw(new Line2D.Double(cx - 26, y, cx + 60, y));
                }
            }
            default -> throw new IllegalArgumentException(icon);
        }
    }

    /** A four-pointed sparkle with concave sides. */
    static void drawSpark(Graphics2D g, double cx, double cy, double r) {
        GeneralPath p = new GeneralPath();
        double k = r * 0.18;
        p.moveTo(cx, cy - r);
        p.quadTo(cx + k, cy - k, cx + r, cy);
        p.quadTo(cx + k, cy + k, cx, cy + r);
        p.quadTo(cx - k, cy + k, cx - r, cy);
        p.quadTo(cx - k, cy - k, cx, cy - r);
        p.closePath();
        g.fill(p);
    }
}
