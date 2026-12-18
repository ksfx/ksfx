package ch.ksfx.services.project;

import ch.ksfx.dao.ProjectDAO;
import ch.ksfx.model.Project;
import ch.ksfx.model.ProjectLogo;
import io.ebean.DB;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Project logos: every upload is decoded and re-encoded as a PNG of at most {@value #MAX_EDGE}px,
 * so only images KSFX can actually read get stored (the browser's content type is not trusted)
 * and the database stays small. No SVG on purpose - it can carry scripts.
 */
@Service
public class ProjectLogoService
{
    public static final long MAX_UPLOAD_BYTES = 1024 * 1024;
    public static final int MAX_EDGE = 256;
    /** Larger sources are refused before decoding (a small file can still unpack to a huge bitmap). */
    private static final int MAX_SOURCE_EDGE = 8000;
    private static final List<String> FORMATS = Arrays.asList("png", "jpeg", "gif", "webp");

    private final ProjectDAO projectDAO;

    public ProjectLogoService(ProjectDAO projectDAO)
    {
        this.projectDAO = projectDAO;
    }

    public ProjectLogo getLogo(Long projectId)
    {
        return DB.find(ProjectLogo.class, projectId);
    }

    /** Stores the logo; throws IllegalArgumentException with a message for the user otherwise. */
    public void saveLogo(Project project, byte[] upload)
    {
        if (upload == null || upload.length == 0) {
            throw new IllegalArgumentException("Please choose an image file.");
        }

        if (upload.length > MAX_UPLOAD_BYTES) {
            throw new IllegalArgumentException("The logo may be at most 1 MB.");
        }

        byte[] png = toPng(scale(read(upload)));
        ProjectLogo logo = getLogo(project.getId());

        if (logo == null) {
            logo = new ProjectLogo();
            logo.setProjectId(project.getId());
            logo.setContentType("image/png");
            logo.setImageData(png);
            DB.insert(logo);
        } else {
            logo.setContentType("image/png");
            logo.setImageData(png);
            DB.update(logo);
        }

        project.setLogoUpdatedAt(new Date());
        projectDAO.saveOrUpdateProject(project);
    }

    public void deleteLogo(Project project)
    {
        DB.find(ProjectLogo.class).where().eq("projectId", project.getId()).delete();
        project.setLogoUpdatedAt(null);
        projectDAO.saveOrUpdateProject(project);
    }

    private BufferedImage read(byte[] upload)
    {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);

            if (readers == null || !readers.hasNext()) {
                throw new IllegalArgumentException("This is not a PNG, JPEG, GIF or WebP image.");
            }

            ImageReader reader = readers.next();

            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);

                if (format.equals("jpg")) {
                    format = "jpeg";
                }

                if (!FORMATS.contains(format)) {
                    throw new IllegalArgumentException("Only PNG, JPEG, GIF and WebP images are possible.");
                }

                reader.setInput(in, true, true);

                if (reader.getWidth(0) > MAX_SOURCE_EDGE || reader.getHeight(0) > MAX_SOURCE_EDGE) {
                    throw new IllegalArgumentException("The image is too large (at most " + MAX_SOURCE_EDGE + " pixels per side).");
                }

                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalArgumentException) {
                throw (IllegalArgumentException) e;
            }

            throw new IllegalArgumentException("The image could not be read.");
        }
    }

    /** Fits the image into MAX_EDGE x MAX_EDGE (aspect ratio kept, never enlarged), with transparency. */
    private BufferedImage scale(BufferedImage source)
    {
        int width = source.getWidth();
        int height = source.getHeight();
        double factor = Math.min(1.0, (double) MAX_EDGE / Math.max(width, height));
        int targetWidth = Math.max(1, (int) Math.round(width * factor));
        int targetHeight = Math.max(1, (int) Math.round(height * factor));
        BufferedImage current = source;

        // Halving in steps keeps large logos sharp (a single bilinear step aliases badly).
        while (current.getWidth() / 2 >= targetWidth && current.getHeight() / 2 >= targetHeight) {
            current = draw(current, current.getWidth() / 2, current.getHeight() / 2);
        }

        return draw(current, targetWidth, targetHeight);
    }

    private BufferedImage draw(BufferedImage source, int width, int height)
    {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = target.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(source, 0, 0, width, height, null);
        g.dispose();

        return target;
    }

    private byte[] toPng(BufferedImage image)
    {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);

            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("The image could not be converted.");
        }
    }
}
