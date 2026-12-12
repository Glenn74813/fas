package ph.gov.pcso.fas.shared.reference;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.oned.Code128Writer;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

/**
 * The document number as a Code 128 barcode for printed forms (TOR 11.10; Increment 150): disbursement vouchers,
 * cashier receipts and e-invoices, and checks print it so that the scan field opens the record. A keyboard-wedge scanner
 * reads it back as the number followed by Enter.
 */
public final class Barcodes {

    private Barcodes() {
    }

    /** The text as a Code 128 barcode, a PNG data URI for {@code <img src>} in templates and screens; empty for no text. */
    public static String code128(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        try {
            var matrix = new Code128Writer().encode(text, BarcodeFormat.CODE_128, 0, 0);
            int scale = 2, height = 60, w = matrix.getWidth();
            var image = new java.awt.image.BufferedImage(w * scale, height, java.awt.image.BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < w * scale; x++) {
                    image.setRGB(x, y, matrix.get(x / scale, 0) ? 0x000000 : 0xFFFFFF);
                }
            }
            var png = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", png);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray());
        } catch (Exception e) {
            return "";
        }
    }
}
