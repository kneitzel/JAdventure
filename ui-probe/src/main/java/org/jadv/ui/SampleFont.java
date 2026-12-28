package org.jadv.ui;

import com.jme3.asset.AssetManager;
import com.jme3.font.BitmapCharacter;
import com.jme3.font.BitmapCharacterSet;
import com.jme3.font.BitmapFont;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;

/** Original 5 by 7 test glyphs. Each number encodes one row, leftmost bit first. */
final class SampleFont {
    /** Only the characters in the synthetic inputs plus the size reference used by Lemur. */
    private static final String LETTERS = "*äöüß@éwAM12";
    /** One row pattern per glyph in LETTERS. */
    private static final int[][] INK = {
            {0, 4, 21, 14, 21, 4, 0}, {10, 0, 14, 1, 15, 17, 15}, {10, 0, 14, 17, 17, 17, 14},
            {10, 0, 17, 17, 17, 17, 15}, {12, 18, 18, 28, 18, 18, 20}, {14, 17, 23, 21, 23, 16, 14},
            {2, 4, 14, 17, 31, 16, 15}, {0, 0, 17, 17, 21, 21, 10}, {14, 17, 17, 31, 17, 17, 17},
            {17, 27, 21, 17, 17, 17, 17}, {4, 12, 4, 4, 4, 4, 14}, {14, 17, 1, 2, 4, 8, 31}
    };

    /** No state. */
    private SampleFont() {
    }

    /** Create an in-memory atlas with no system or bundled font dependency.
     * @param assets jME materials
     * @return the test font
     */
    static BitmapFont create(AssetManager assets) {
        var chars = new BitmapCharacterSet();
        chars.setWidth(128);
        chars.setHeight(8);
        chars.setRenderedSize(8);
        chars.setLineHeight(8);
        chars.setBase(7);
        var data = BufferUtils.createByteBuffer(128 * 8 * 4);
        for (int i = 0; i < LETTERS.length(); i++) {
            var glyph = new BitmapCharacter();
            glyph.setChar(LETTERS.charAt(i));
            glyph.setX(i * 8);
            glyph.setWidth(5);
            glyph.setHeight(7);
            glyph.setXAdvance(6);
            chars.addCharacter(glyph.getChar(), glyph);
            for (int y = 0; y < 7; y++) {
                for (int x = 0; x < 5; x++) {
                    if ((INK[i][y] & (16 >> x)) != 0) {
                        data.putInt(4 * ((7 - y) * 128 + i * 8 + x), -1);
                    }
                }
            }
        }
        var texture = new Texture2D(new Image(Image.Format.RGBA8, 128, 8, data, ColorSpace.Linear));
        texture.setMagFilter(Texture.MagFilter.Nearest);
        texture.setMinFilter(Texture.MinFilter.NearestNoMipMaps);
        var page = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        page.setTexture("ColorMap", texture);
        page.setBoolean("VertexColor", true);
        page.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.Alpha);
        var font = new BitmapFont();
        font.setCharSet(chars);
        font.setPages(new Material[]{page});
        return font;
    }
}
