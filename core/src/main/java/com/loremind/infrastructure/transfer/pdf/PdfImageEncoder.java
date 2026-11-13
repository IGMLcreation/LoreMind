package com.loremind.infrastructure.transfer.pdf;

import com.loremind.domain.files.ports.FileStorage;
import com.loremind.domain.images.ports.ImageStorage;
import com.loremind.infrastructure.persistence.entity.ImageJpaEntity;
import com.loremind.infrastructure.persistence.entity.StoredFileJpaEntity;
import com.loremind.infrastructure.persistence.jpa.ImageJpaRepository;
import com.loremind.infrastructure.persistence.jpa.StoredFileJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;

/**
 * Charge les images LoreMind (portraits, illustrations) et les battlemaps (fichiers
 * stockes) et les prepare pour l'inlining PDF : lecture du binaire via le stockage,
 * redimensionnement (max PORTRAIT_MAX / ILLUSTRATION_MAX px), re-encodage JPEG sur fond
 * blanc (aplatit la transparence) et sortie en data-URI. Le decodeur WebP TwelveMonkeys
 * (present au classpath) permet de decoder aussi les WebP. Tout echec de decodage renvoie
 * null : l'image est simplement omise du livret plutot que de casser l'export.
 * <p>
 * Une {@link Spec} precise la preparation : cote max, couleur sur laquelle la transparence est
 * aplatie, et recadrage centre a un rapport largeur/hauteur donne (planche pleine page : le
 * moteur de rendu ne sait pas rogner proprement une image qui deborde de la page).
 */
@Component
class PdfImageEncoder {

    private static final Logger log = LoggerFactory.getLogger(PdfImageEncoder.class);

    /** Cotes max (px) avant re-encodage : portraits compacts, battlemaps/illustrations larges. */
    static final int PORTRAIT_MAX = 700;
    static final int ILLUSTRATION_MAX = 1500;

    /**
     * Preparation d'une image.
     *
     * @param maxDim    plus grande cote, en pixels, apres redimensionnement
     * @param matte     couleur sous les zones transparentes (le JPEG n'a pas de transparence)
     * @param cropRatio rapport largeur/hauteur auquel recadrer l'image (centree) ; 0 = entiere
     */
    record Spec(int maxDim, Color matte, double cropRatio) {
        static Spec of(int maxDim) {
            return new Spec(maxDim, Color.WHITE, 0);
        }

        Spec matte(Color color) {
            return new Spec(maxDim, color, cropRatio);
        }

        Spec cropped(double widthOverHeight) {
            return new Spec(maxDim, matte, widthOverHeight);
        }
    }

    private final ImageJpaRepository imageRepo;
    private final StoredFileJpaRepository storedFileRepo;
    private final ImageStorage imageStorage;
    private final FileStorage fileStorage;

    PdfImageEncoder(ImageJpaRepository imageRepo, StoredFileJpaRepository storedFileRepo,
                    ImageStorage imageStorage, FileStorage fileStorage) {
        this.imageRepo = imageRepo;
        this.storedFileRepo = storedFileRepo;
        this.imageStorage = imageStorage;
        this.fileStorage = fileStorage;
    }

    /** Image LoreMind re-encodee (data-URI JPEG redimensionne), ou null. */
    PdfImage image(String imageId, int maxDim) {
        return image(imageId, Spec.of(maxDim));
    }

    /**
     * Legende d'une image, ou null. Le modele n'en porte pas aujourd'hui (une image n'a qu'un
     * nom de fichier) : toujours null, donc aucune legende libre dans un export reel. Point de
     * branchement unique le jour ou le champ existera ; le livret de demonstration le
     * surcharge pour montrer le rendu vise.
     */
    String caption(String imageId) {
        return null;
    }

    /** Pixels d'une image LoreMind preparee selon {@code spec} (dessin direct dans le PDF), ou null. */
    BufferedImage raster(String imageId, Spec spec) {
        if (imageId == null || imageId.isBlank()) return null;
        ImageJpaEntity e;
        try {
            e = imageRepo.findById(Long.parseLong(imageId)).orElse(null);
        } catch (NumberFormatException ex) {
            return null;
        }
        if (e == null) return null;
        InputStream in = imageStorage.download(e.getStorageKey());
        if (in == null) return null;
        try (in) {
            return prepare(in, spec, imageId);
        } catch (IOException | RuntimeException ex) {
            log.warn("Image PDF ignoree ({}) : {}", imageId, ex.getMessage());
            return null;
        }
    }

    /** Image LoreMind preparee selon {@code spec}, ou null. */
    PdfImage image(String imageId, Spec spec) {
        if (imageId == null || imageId.isBlank()) return null;
        ImageJpaEntity e;
        try {
            e = imageRepo.findById(Long.parseLong(imageId)).orElse(null);
        } catch (NumberFormatException ex) {
            return null;
        }
        if (e == null) return null;
        return encode(imageStorage.download(e.getStorageKey()), spec, imageId);
    }

    /** Battlemap (fichier stocke) re-encodee, seulement si c'est une image (pas une video). */
    PdfImage fileImage(String fileId) {
        return fileImage(fileId, ILLUSTRATION_MAX);
    }

    /** Idem, avec une cote max choisie (cartes pleine page de l'annexe : plus fines). */
    PdfImage fileImage(String fileId, int maxDim) {
        return fileImage(fileId, Spec.of(maxDim));
    }

    /** Battlemap preparee selon {@code spec}, ou null (video, fichier absent ou illisible). */
    PdfImage fileImage(String fileId, Spec spec) {
        if (fileId == null || fileId.isBlank()) return null;
        StoredFileJpaEntity e;
        try {
            e = storedFileRepo.findById(Long.parseLong(fileId)).orElse(null);
        } catch (NumberFormatException ex) {
            return null;
        }
        if (e == null) return null;
        String ct = e.getContentType();
        if (ct == null || !ct.startsWith("image/")) return null; // mp4/webm -> ignore
        return encode(fileStorage.download(e.getStorageKey()), spec, fileId);
    }

    /** Lit un flux image, le recadre si demande, le redimensionne et le re-encode en data-URI JPEG. */
    private PdfImage encode(InputStream in, Spec spec, String ref) {
        if (in == null) return null;
        try (in) {
            BufferedImage dst = prepare(in, spec, ref);
            if (dst == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(dst, "jpeg", out);
            return new PdfImage("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(out.toByteArray()),
                    dst.getWidth(), dst.getHeight());
        } catch (IOException | RuntimeException ex) {
            log.warn("Image PDF ignoree ({}) : {}", ref, ex.getMessage());
            return null;
        }
    }

    /** Lit un flux image, le recadre si demande, le redimensionne et aplatit sa transparence. */
    private static BufferedImage prepare(InputStream in, Spec spec, String ref) throws IOException {
        BufferedImage src = ImageIO.read(in);
        if (src == null) {
            log.debug("Image PDF ignoree (format non decode) : {}", ref);
            return null;
        }
        if (spec.cropRatio() > 0) src = crop(src, spec.cropRatio());
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = Math.min(1.0, (double) spec.maxDim() / Math.max(w, h));
        int nw = Math.max(1, (int) Math.round(w * scale));
        int nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(spec.matte()); // fond uni : aplatit la transparence (JPEG sans alpha)
        g.fillRect(0, 0, nw, nh);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    /** Plus grande partie centree de l'image au rapport largeur/hauteur demande. */
    private static BufferedImage crop(BufferedImage src, double widthOverHeight) {
        int w = src.getWidth();
        int h = src.getHeight();
        int cw = (int) Math.min(w, Math.round(h * widthOverHeight));
        int ch = (int) Math.min(h, Math.round(w / widthOverHeight));
        if (cw < 1 || ch < 1) return src;
        return src.getSubimage((w - cw) / 2, (h - ch) / 2, cw, ch);
    }
}
