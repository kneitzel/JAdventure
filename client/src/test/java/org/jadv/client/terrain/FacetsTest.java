package org.jadv.client.terrain;

import javafx.scene.image.WritableImage;
import javafx.scene.shape.TriangleMesh;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Uniform floor cells share atlas coordinates without losing geometry. */
@Tag("JADV-64")
final class FacetsTest {
    /** Created by JUnit. */
    FacetsTest() {}

    /** Vary the background, shade and image independently after one uniform block. */
    @Test void atlas() {
        var facets=new Facets();
        var tile=new WritableImage(8,8);
        for (int i=0;i<67;i++) {
            int first=facets.vertex(i,0,0);
            facets.vertex(i+1,0,0);
            facets.vertex(i+1,0,1);
            facets.vertex(i,0,1);
            facets.memory(i==65);
            facets.texture(first,i==66?new WritableImage(8,8):tile,i==64?1:0);
        }
        var mesh=(TriangleMesh)facets.finish().getMesh();
        assertEquals(4*4*2,mesh.getTexCoords().size());
        assertEquals(67*2*6,mesh.getFaces().size());
        for (int i=0;i<64;i++) assertEquals(0,mesh.getFaces().get(i*12+1));
    }
}
