package org.jadv.client.render.asset;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.jadv.protocol.terrain.Texture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Own synthetic raster only, in a fresh cache. */
@Tag("JADV-64")
final class TextureCacheTest {
    /** Created by JUnit. */
    TextureCacheTest() {}

    /**
     * @param side edge in pixels
     * @return own regular RGB pattern
     * @throws IOException if the local encoder fails
     */
    private byte[] pattern(int side) throws IOException {
        var image=new BufferedImage(side,side,BufferedImage.TYPE_INT_RGB);
        for (int y=0;y<side;y++) for (int x=0;x<side;x++) image.setRGB(x,y,(x*971+y*379)&0xffffff);
        var out=new ByteArrayOutputStream();
        ImageIO.write(image,"png",out);
        return out.toByteArray();
    }

    /**
     * @param temp disposable directory
     * @throws IOException on an unexpected cache error
     */
    @Test void reuse(@TempDir Path temp) throws IOException {
        var png=pattern(32);
        var digest=Texture.digest(png);
        var counter=new AtomicInteger();
        TextureCache.Source server=()->{ counter.incrementAndGet(); return png; };
        assertArrayEquals(png,new TextureCache(temp).load(digest,server));
        assertArrayEquals(png,new TextureCache(temp).load(digest,server));
        assertEquals(1,counter.get());
        Files.writeString(temp.resolve(digest+".png"),"stale");
        assertArrayEquals(png,new TextureCache(temp).load(digest,server));
        assertEquals(2,counter.get());
        assertThrows(IOException.class,()->new TextureCache(temp).load("../wrong",server));
        assertThrows(IllegalArgumentException.class,()->new TextureCache(temp).load("0".repeat(64),server));
        assertEquals(0,Materials.optionalImage(()->new TextureCache(temp).load("0".repeat(64),server)).length);
        assertThrows(IOException.class,()->Materials.optionalImage(()->{ throw new IOException(); }));
        assertFalse(Files.exists(temp.resolve("0".repeat(64)+".png")));
    }

    /** @throws IOException on encoder failure */
    @Test void invalid() throws IOException {
        assertEquals(8,Texture.check(pattern(8)).getWidth());
        assertThrows(IllegalArgumentException.class,()->Texture.check(pattern(7)));
        assertThrows(IllegalArgumentException.class,()->Texture.check(pattern(257)));
        assertThrows(IllegalArgumentException.class,()->Texture.check(new byte[Texture.LIMIT+1]));
        assertThrows(IllegalArgumentException.class,()->Texture.check(new byte[500]));
        var bad=pattern(32);
        bad[45]^=1;
        assertThrows(IllegalArgumentException.class,()->Texture.check(bad));
        assertThrows(IllegalArgumentException.class,()->Texture.check(java.util.Arrays.copyOf(pattern(32),62)));
    }
}
