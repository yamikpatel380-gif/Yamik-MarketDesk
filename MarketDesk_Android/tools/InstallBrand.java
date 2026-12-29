import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;

class InstallBrand {
    private static final String[] DENSITIES = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
    private static final int[] PIXELS = {48, 72, 96, 144, 192};

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Use: java tools/InstallBrand.java path-to-logo.png");
        Path image = Path.of(args[0]).toAbsolutePath();
        Path res = Path.of("app/src/main/res");
        if (!Files.isDirectory(res)) throw new IllegalArgumentException("Run this command from the Android project directory.");
        String format;
        BufferedImage bitmap;
        try (var in = ImageIO.createImageInputStream(image.toFile())) {
            if (in == null) throw new IllegalArgumentException("Open a local PNG or JPEG file.");
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IllegalArgumentException("Supply the original PNG or JPEG file.");
            var reader = readers.next();
            try {
                format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg")) throw new IllegalArgumentException("Supply the original PNG or JPEG file.");
                reader.setInput(in);
                bitmap = reader.read(0);
            } finally { reader.dispose(); }
        }

        Path originalDir = Files.createDirectories(res.resolve("drawable-nodpi"));
        Path source = originalDir.resolve(format.equals("png") ? "marketdesk_official.png" : "marketdesk_official.jpg");
        if (!source.toAbsolutePath().normalize().equals(image.normalize())) Files.copy(image, source, StandardCopyOption.REPLACE_EXISTING);
        Files.deleteIfExists(originalDir.resolve(format.equals("png") ? "marketdesk_official.jpg" : "marketdesk_official.png"));
        for (int i = 0; i < DENSITIES.length; i++) {
            Path dir = Files.createDirectories(res.resolve("mipmap-" + DENSITIES[i]));
            writeIcon(bitmap, PIXELS[i], false, dir.resolve("marketdesk_launcher.png"));
            writeIcon(bitmap, PIXELS[i], true, dir.resolve("marketdesk_launcher_round.png"));
        }
        Files.writeString(res.resolve("values/branding.xml"), """
                <resources>
                    <bool name="marketdesk_uses_supplied_logo">true</bool>
                    <color name="marketdesk_launcher_background">#000000</color>
                    <item name="marketdesk_logo" type="drawable">@drawable/marketdesk_official</item>
                </resources>
                """);
    }

    private static void writeIcon(BufferedImage original, int size, boolean round, Path path) throws Exception {
        BufferedImage icon = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D canvas = icon.createGraphics();
        try {
            var shape = round
                    ? new java.awt.geom.Ellipse2D.Double(size * .02, size * .02, size * .96, size * .96)
                    : new java.awt.geom.RoundRectangle2D.Double(size * .02, size * .02, size * .96, size * .96,
                            size * .28, size * .28);
            canvas.setClip(shape);
            canvas.setColor(Color.BLACK);
            canvas.fill(shape);
            canvas.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            double scale = size * (round ? .90 : .93) / Math.max(original.getWidth(), original.getHeight());
            int width = Math.max(1, (int) Math.round(original.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(original.getHeight() * scale));
            canvas.drawImage(original, (size - width) / 2, (size - height) / 2, width, height, null);
        } finally { canvas.dispose(); }
        ImageIO.write(icon, "png", path.toFile());
    }
}
