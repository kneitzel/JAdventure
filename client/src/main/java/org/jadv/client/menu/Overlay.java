package org.jadv.client.menu;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.scene.Geometry;
import com.jme3.scene.shape.Quad;
import com.jme3.texture.Image;
import com.jme3.texture.Texture2D;
import com.jme3.texture.Texture;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.function.Consumer;

/** Rasterise the current controls only when they change, with bounded texture memory. */
public final class Overlay {
    /** GUI quad in viewport units. */
    @lombok.Getter
    private final Geometry panel = new Geometry("Bedienung", new Quad(1, 1));
    /** Material reused on each resize. */
    private final Material paint;
    /** Transparent drawing surface. */
    private BufferedImage canvas;
    /** Shared jME texture. */
    private Image image;
    /** Native upload buffer with explicit RGBA ordering. */
    private IntBuffer pixels;

    /** Prepare the common alpha material.
     * @param assets application material loader
     */
    public Overlay(AssetManager assets) {
        paint = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        paint.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.Alpha);
        panel.setMaterial(paint);
    }

    /** Replace the texture when the required size changes.
     * @param width design width
     * @param height design height
     * @param draw draws labels and controls in logical units
     */
    public void draw(int width, int height, Consumer<Graphics2D> draw) {
        int w = Math.min(2560, width * 2);
        int h = Math.min(1800, height * 2);
        if (canvas == null || canvas.getWidth() != w || canvas.getHeight() != h) {
            if (image != null) image.dispose();
            canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            var buffer = BufferUtils.createByteBuffer(w * h * 4);
            pixels = buffer.order(ByteOrder.BIG_ENDIAN).asIntBuffer();
            image = new Image(Image.Format.RGBA8, w, h, buffer, ColorSpace.Linear);
            var texture = new Texture2D(image);
            texture.setMinFilter(Texture.MinFilter.BilinearNoMipMaps);
            paint.setTexture("ColorMap", texture);
        }
        Graphics2D g = canvas.createGraphics();
        try {
            g.setBackground(new Color(0, true));
            g.clearRect(0, 0, w, h);
            g.scale(w / (double) width, h / (double) height);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            draw.accept(g);
        } finally {
            g.dispose();
        }
        int[] data = ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();
        pixels.clear();
        for (int y = h - 1; y >= 0; y--) {
            for (int x = 0; x < w; x++) pixels.put(Integer.rotateLeft(data[y * w + x], 8));
        }
        image.setUpdateNeeded();
    }
}
