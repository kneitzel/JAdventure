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
    /** Texture row width in pixels, with eight pixels reserved per glyph. */
    private static final int ATLAS_WIDTH = 1024;
    /** Texture height, glyph stride and nominal font size in pixels. */
    private static final int CELL = 8;

    /** One original glyph with its seven rows from top to bottom.
     * @param letter displayed character
     * @param rows masks for the five columns
     */
    private record Glyph(char letter, int... rows) { }

    /** German letters, digits and punctuation for invented keyboard input and visible labels. */
    private static final Glyph[] GLYPHS = {
            new Glyph('A', 14, 17, 17, 31, 17, 17, 17),
            new Glyph('B', 30, 17, 17, 30, 17, 17, 30),
            new Glyph('C', 14, 17, 16, 16, 16, 17, 14),
            new Glyph('D', 30, 17, 17, 17, 17, 17, 30),
            new Glyph('E', 31, 16, 16, 30, 16, 16, 31),
            new Glyph('F', 31, 16, 16, 30, 16, 16, 16),
            new Glyph('G', 14, 17, 16, 23, 17, 17, 15),
            new Glyph('H', 17, 17, 17, 31, 17, 17, 17),
            new Glyph('I', 14, 4, 4, 4, 4, 4, 14),
            new Glyph('J', 7, 2, 2, 2, 18, 18, 12),
            new Glyph('K', 18, 20, 24, 16, 24, 20, 18),
            new Glyph('L', 16, 16, 16, 16, 16, 16, 31),
            new Glyph('M', 17, 27, 21, 17, 17, 17, 17),
            new Glyph('N', 17, 25, 21, 19, 17, 17, 17),
            new Glyph('O', 14, 17, 17, 17, 17, 17, 14),
            new Glyph('P', 30, 17, 17, 30, 16, 16, 16),
            new Glyph('Q', 14, 17, 17, 17, 21, 18, 13),
            new Glyph('R', 30, 17, 17, 30, 20, 18, 17),
            new Glyph('S', 15, 16, 16, 14, 1, 1, 30),
            new Glyph('T', 31, 4, 4, 4, 4, 4, 4),
            new Glyph('U', 17, 17, 17, 17, 17, 17, 14),
            new Glyph('V', 17, 17, 17, 17, 17, 10, 4),
            new Glyph('W', 17, 17, 17, 17, 21, 21, 10),
            new Glyph('X', 17, 17, 10, 4, 10, 17, 17),
            new Glyph('Y', 17, 17, 10, 4, 4, 4, 4),
            new Glyph('Z', 31, 1, 2, 4, 8, 16, 31),
            new Glyph('a', 0, 0, 14, 1, 15, 17, 15),
            new Glyph('b', 16, 16, 30, 17, 17, 17, 30),
            new Glyph('c', 0, 0, 14, 17, 16, 17, 14),
            new Glyph('d', 1, 1, 15, 17, 17, 17, 15),
            new Glyph('e', 0, 0, 14, 17, 31, 16, 15),
            new Glyph('f', 6, 9, 8, 28, 8, 8, 8),
            new Glyph('g', 0, 0, 15, 17, 15, 1, 14),
            new Glyph('h', 16, 16, 30, 17, 17, 17, 17),
            new Glyph('i', 4, 0, 12, 4, 4, 4, 14),
            new Glyph('j', 2, 0, 6, 2, 2, 18, 12),
            new Glyph('k', 16, 16, 18, 20, 24, 20, 18),
            new Glyph('l', 12, 4, 4, 4, 4, 4, 14),
            new Glyph('m', 0, 0, 26, 21, 21, 21, 21),
            new Glyph('n', 0, 0, 30, 17, 17, 17, 17),
            new Glyph('o', 0, 0, 14, 17, 17, 17, 14),
            new Glyph('p', 0, 0, 30, 17, 30, 16, 16),
            new Glyph('q', 0, 0, 15, 17, 15, 1, 1),
            new Glyph('r', 0, 0, 22, 25, 16, 16, 16),
            new Glyph('s', 0, 0, 15, 16, 14, 1, 30),
            new Glyph('t', 8, 8, 28, 8, 8, 9, 6),
            new Glyph('u', 0, 0, 17, 17, 17, 17, 15),
            new Glyph('v', 0, 0, 17, 17, 17, 10, 4),
            new Glyph('w', 0, 0, 17, 17, 21, 21, 10),
            new Glyph('x', 0, 0, 17, 10, 4, 10, 17),
            new Glyph('y', 0, 0, 17, 17, 15, 1, 14),
            new Glyph('z', 0, 0, 31, 2, 4, 8, 31),
            new Glyph('Ä', 10, 0, 14, 17, 31, 17, 17),
            new Glyph('Ö', 10, 0, 14, 17, 17, 17, 14),
            new Glyph('Ü', 10, 0, 17, 17, 17, 17, 14),
            new Glyph('ä', 10, 0, 14, 1, 15, 17, 15),
            new Glyph('ö', 10, 0, 14, 17, 17, 17, 14),
            new Glyph('ü', 10, 0, 17, 17, 17, 17, 15),
            new Glyph('ẞ', 14, 17, 16, 30, 17, 17, 30),
            new Glyph('ß', 12, 18, 18, 28, 18, 18, 20),
            new Glyph('É', 2, 4, 31, 16, 30, 16, 31),
            new Glyph('é', 2, 4, 14, 17, 31, 16, 15),
            new Glyph('0', 14, 17, 19, 21, 25, 17, 14),
            new Glyph('1', 4, 12, 4, 4, 4, 4, 14),
            new Glyph('2', 14, 17, 1, 2, 4, 8, 31),
            new Glyph('3', 30, 1, 1, 14, 1, 1, 30),
            new Glyph('4', 2, 6, 10, 18, 31, 2, 2),
            new Glyph('5', 31, 16, 16, 30, 1, 1, 30),
            new Glyph('6', 14, 16, 16, 30, 17, 17, 14),
            new Glyph('7', 31, 1, 2, 4, 8, 8, 8),
            new Glyph('8', 14, 17, 17, 14, 17, 17, 14),
            new Glyph('9', 14, 17, 17, 15, 1, 1, 14),
            new Glyph(' ', 0, 0, 0, 0, 0, 0, 0),
            new Glyph('!', 4, 4, 4, 4, 4, 0, 4),
            new Glyph('"', 10, 10, 0, 0, 0, 0, 0),
            new Glyph('#', 10, 10, 31, 10, 31, 10, 10),
            new Glyph('$', 4, 15, 20, 14, 5, 30, 4),
            new Glyph('%', 25, 26, 2, 4, 8, 11, 19),
            new Glyph('&', 12, 18, 20, 8, 21, 18, 13),
            new Glyph('\'', 4, 4, 8, 0, 0, 0, 0),
            new Glyph('(', 2, 4, 8, 8, 8, 4, 2),
            new Glyph(')', 8, 4, 2, 2, 2, 4, 8),
            new Glyph('*', 0, 4, 21, 14, 21, 4, 0),
            new Glyph('+', 0, 4, 4, 31, 4, 4, 0),
            new Glyph(',', 0, 0, 0, 0, 0, 4, 8),
            new Glyph('-', 0, 0, 0, 14, 0, 0, 0),
            new Glyph('.', 0, 0, 0, 0, 0, 0, 4),
            new Glyph('/', 1, 2, 2, 4, 8, 8, 16),
            new Glyph(':', 0, 0, 4, 0, 0, 4, 0),
            new Glyph(';', 0, 0, 4, 0, 0, 4, 8),
            new Glyph('<', 1, 2, 4, 8, 4, 2, 1),
            new Glyph('=', 0, 0, 31, 0, 31, 0, 0),
            new Glyph('>', 16, 8, 4, 2, 4, 8, 16),
            new Glyph('?', 14, 17, 1, 2, 4, 0, 4),
            new Glyph('@', 14, 17, 23, 21, 23, 16, 14),
            new Glyph('[', 14, 8, 8, 8, 8, 8, 14),
            new Glyph('\\', 16, 8, 8, 4, 2, 2, 1),
            new Glyph(']', 14, 2, 2, 2, 2, 2, 14),
            new Glyph('^', 4, 10, 17, 0, 0, 0, 0),
            new Glyph('_', 0, 0, 0, 0, 0, 0, 31),
            new Glyph('`', 8, 4, 0, 0, 0, 0, 0),
            new Glyph('{', 6, 8, 8, 16, 8, 8, 6),
            new Glyph('|', 4, 4, 4, 4, 4, 4, 4),
            new Glyph('}', 12, 2, 2, 1, 2, 2, 12),
            new Glyph('~', 0, 0, 0, 9, 22, 0, 0),
            new Glyph('´', 2, 4, 0, 0, 0, 0, 0),
            new Glyph('°', 4, 10, 4, 0, 0, 0, 0),
            new Glyph('§', 14, 16, 14, 17, 14, 1, 14),
            new Glyph('€', 7, 8, 30, 8, 28, 8, 7)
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
        chars.setWidth(ATLAS_WIDTH);
        chars.setHeight(CELL);
        chars.setRenderedSize(CELL);
        chars.setLineHeight(CELL);
        chars.setBase(7);
        var data = BufferUtils.createByteBuffer(ATLAS_WIDTH * CELL * 4);
        for (int i = 0; i < GLYPHS.length; i++) {
            var sample = GLYPHS[i];
            var glyph = new BitmapCharacter();
            glyph.setChar(sample.letter());
            glyph.setX(i * CELL);
            glyph.setWidth(5);
            glyph.setHeight(7);
            glyph.setXAdvance(6);
            chars.addCharacter(glyph.getChar(), glyph);
            for (int y = 0; y < sample.rows().length; y++) {
                for (int x = 0; x < 5; x++) {
                    if ((sample.rows()[y] & (16 >> x)) != 0) {
                        data.putInt(4 * ((7 - y) * ATLAS_WIDTH + i * CELL + x), -1);
                    }
                }
            }
        }
        var texture = new Texture2D(new Image(Image.Format.RGBA8, ATLAS_WIDTH, CELL, data, ColorSpace.Linear));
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
