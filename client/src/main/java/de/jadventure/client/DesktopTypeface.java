package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.font.BitmapCharacter;
import com.jme3.font.BitmapCharacterSet;
import com.jme3.font.BitmapFont;
import com.jme3.material.Material;
import com.jme3.material.RenderState.BlendMode;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Rasterize the host logical sans-serif font into a local desktop bitmap atlas.
 *
 * <p>Create the font through {@link #create(AssetManager)} with the current renderer's
 * asset manager. The implementation uses locally drawn glyphs and metrics for the
 * native panel text. The atlas is a rendering resource, so account messages and
 * persisted desktop settings carry no font objects.</p>
 */
final class DesktopTypeface {
    /** Allocation in pixels for an individual glyph. */
    private static final int CELL = 48;
    /** Width and height of a grid holding all the supported characters. */
    private static final int SIDE = 16 * CELL;
    /** Size of the local logical typeface before render scaling. */
    private static final int SIZE = 23;

    /** This builder does not keep any host glyph or native window state. */
    private DesktopTypeface() { }

    /**
     * Render the local glyph atlas in memory, without loading a bundled font asset.
     * @param assets material loader
     * @return jME text renderer's alphabet and locally rasterized texture
     */
    static BitmapFont create(AssetManager assets) {
        var canvas = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_ARGB);
        var graphics = canvas.createGraphics();
        var glyphs = new BitmapCharacterSet();
        try {
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, SIZE));
            graphics.setColor(Color.WHITE);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            var metrics = graphics.getFontMetrics();
            glyphs.setRenderedSize(SIZE);
            glyphs.setLineHeight(metrics.getHeight());
            glyphs.setBase(metrics.getAscent());
            glyphs.setWidth(SIDE);
            glyphs.setHeight(SIDE);
            for (char code = 32; code < 256; code++) {
                if (!Character.isISOControl(code)) {
                    String letter = Character.toString(code);
                    int x = code % 16 * CELL;
                    int y = code / 16 * CELL;
                    graphics.drawString(letter, x + 1, y + metrics.getAscent());
                    var glyph = new BitmapCharacter(code);
                    glyph.setX(x);
                    glyph.setY(y);
                    glyph.setWidth(metrics.charWidth(code) + 2);
                    glyph.setHeight(metrics.getHeight());
                    glyph.setXAdvance(metrics.charWidth(code));
                    glyphs.addCharacter(code, glyph);
                }
            }
        } finally {
            graphics.dispose();
        }
        return bitmapFont(assets, canvas, glyphs);
    }

    /**
     * Build jME's font page from the local raster and its character metrics.
     * @param assets material loader
     * @param canvas host-generated glyphs
     * @param glyphs positions and advances
     * @return display font
     */
    private static BitmapFont bitmapFont(AssetManager assets, BufferedImage canvas, BitmapCharacterSet glyphs) {
        var pixels = BufferUtils.createByteBuffer(SIDE * SIDE * 4);
        for (int y = SIDE - 1; y >= 0; y--) {
            for (int x = 0; x < SIDE; x++) {
                pixels.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) (canvas.getRGB(x, y) >>> 24));
            }
        }
        pixels.flip();
        var texture = new Texture2D(new Image(Image.Format.RGBA8, SIDE, SIDE, pixels, ColorSpace.Linear));
        texture.setMagFilter(Texture.MagFilter.Bilinear);
        texture.setMinFilter(Texture.MinFilter.BilinearNoMipMaps);
        var page = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        page.setTexture("ColorMap", texture);
        page.setBoolean("VertexColor", true);
        page.getAdditionalRenderState().setBlendMode(BlendMode.Alpha);
        var font = new BitmapFont();
        font.setCharSet(glyphs);
        font.setPages(new Material[]{page});
        return font;
    }
}
