package org.jadv.protocol.terrain;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;

/** Static RGB or RGBA PNG only. Check bounds and chunk framing before invoking a decoder. */
public final class Texture {
    /** Maximum stored bytes. */
    public static final int LIMIT=65536;

    /** No state. */
    private Texture() {}

    /**
     * @param bytes exact PNG
     * @return stable content key
     */
    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
    }

    /**
     * @param file untrusted input limited by the caller
     * @return decoded image after structural validation
     */
    public static java.awt.image.BufferedImage check(byte[] file) {
        if (file.length>LIMIT || file.length<57) throw new IllegalArgumentException("PNG-Größe prüfen.");
        var in=ByteBuffer.wrap(file);
        if (in.getLong()!=0x89504e470d0a1a0aL) throw new IllegalArgumentException("PNG erforderlich.");
        int w=0,h=0;
        boolean data=false,end=false;
        while (in.hasRemaining()) {
            if (end || in.remaining()<12) throw new IllegalArgumentException("PNG-Struktur prüfen.");
            int size=in.getInt(),offset=in.position(),kind=in.getInt();
            if (size<0 || size>in.remaining()-4) throw new IllegalArgumentException("Unvollständiges PNG.");
            var crc=new CRC32();
            crc.update(file,offset,size+4);
            switch (kind) {
                case 0x49484452 -> {
                    if (offset!=12 || size!=13) throw new IllegalArgumentException("PNG-Kopf prüfen.");
                    w=in.getInt();
                    h=in.getInt();
                    if (w<8 || w>256 || h<8 || h>256) throw new IllegalArgumentException("8 bis 256 Pixel je Seite.");
                    int depth=in.get(),format=in.get();
                    if (depth!=8 || format!=2 && format!=6 || in.get()!=0 || in.get()!=0 || in.get()!=0)
                        throw new IllegalArgumentException("RGB oder RGBA mit 8 Bit ohne Interlacing verwenden.");
                }
                case 0x49444154 -> {
                    if (w==0) throw new IllegalArgumentException("PNG-Kopf fehlt.");
                    data=true;
                    in.position(in.position()+size);
                }
                case 0x49454e44 -> {
                    if (!data || size!=0) throw new IllegalArgumentException("PNG-Ende prüfen.");
                    end=true;
                }
                default -> throw new IllegalArgumentException("PNG ohne Zusatzdaten exportieren.");
            }
            if ((int)crc.getValue()!=in.getInt()) throw new IllegalArgumentException("Beschädigtes PNG.");
        }
        if (!end) throw new IllegalArgumentException("Unvollständiges PNG.");
        try (var stream=new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(file))) {
            var decoder=ImageIO.getImageReadersByFormatName("png").next();
            try {
                decoder.setInput(stream,true,true);
                var image=decoder.read(0);
                if (image.getWidth()!=w || image.getHeight()!=h) throw new IllegalArgumentException("Ungültige Bildmaße.");
                return image;
            } finally { decoder.dispose(); }
        } catch (IOException | RuntimeException error) { throw new IllegalArgumentException("PNG nicht lesbar.",error); }
    }
}
