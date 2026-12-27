package org.jadv.protocol;

import com.google.protobuf.ByteString;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import static org.jadv.protocol.Patch.SIDE;
import static org.jadv.protocol.Terrain.EDGE;

/** One visit to one instance, owned by a single recipient. Never a source of resource permissions. */
@lombok.NoArgsConstructor
public final class PersonalMap {
    /** At most 128 KiB of remembered cell values. */
    private static final int LIMIT=64;
    /** Fixed stride even on a short or rectangular level. */
    private static final int COLUMNS=32768/EDGE;
    /** Only explicitly personal fixed terrain belongs here. */
    private final LinkedHashMap<Integer,char[]> pages=new LinkedHashMap<>(16,.75f,true);
    /** Last complete release, including temporary observations. */
    private Patch release;
    /** Only an explicitly personal observation may support the next visibility calculation. */
    private Patch personal;
    /** Last projection, shared by both displays until the origin or release changes. */
    private Patch projected;

    /** Drop every reference to the old visit or invalid baseline. */
    public void clear() {
        pages.clear();
        release=personal=projected=null;
    }

    /** Inspect bounded memory use.
     * @return number of resident private pages */
    int resident() { return pages.size(); }

    /** Install only the explicitly marked values of a private recall.
     * @param memory sparse historical data or null when no values were supplied */
    void restore(Patch memory) {
        if (memory!=null) {
            remember(memory,true);
            projected=null;
        }
    }

    /** Discard a superseded private value without learning the new symbol.
     * @param x absolute column
     * @param y absolute row */
    void forget(int x,int y) {
        var page=pages.get(key(x,y));
        if (page!=null) page[offset(x,y)]='?';
        projected=null;
    }

    /** Accept an already reconstructed window. Its current symbols may be borrowed.
     * @param next filtered release or null to withdraw
     * @throws IllegalArgumentException after clearing a visit with inconsistent map dimensions */
    public void replace(Patch next) {
        personal=null;
        if (next==null) {
            clear();
            return;
        }
        checkExtent(next);
        if (next.equals(release)) return;
        remember(next,false);
        release=next;
        projected=null;
    }

    /** Reject a change of coordinate space within a visit.
     * @param next candidate window
     * @throws IllegalArgumentException after clearing the map on a mismatch */
    private void checkExtent(Patch next) {
        if (release!=null && (release.width()!=next.width() || release.height()!=next.height())) {
            clear();
            throw new IllegalArgumentException("Changed map extent");
        }
    }

    /** Apply a confirmed personal step and replace the independent temporary layer.
     * @param step ordered personal input
     * @param shared simultaneous borrowed observations or null on withdrawal
     * @throws IllegalArgumentException after clearing the map for incompatible coordinates,
     * invalid observation parameters, conflicting corrections or an inconsistent sharing layer */
    void advance(SightStep step,Patch shared) {
        try {
            checkExtent(step.changes());
            var next=step.resolve(personal);
            if (shared!=null && (shared.width()!=next.width() || shared.height()!=next.height()
                    || shared.left()!=next.left() || shared.top()!=next.top() || !shared.memory().isEmpty()))
                throw new IllegalArgumentException("Invalid sharing layer");
            remember(next,true);
            personal=next;
            overlay(shared);
        } catch (RuntimeException invalid) {
            clear();
            throw invalid;
        }
    }

    /** Replace the temporary layer or reproject recalled history without tracing already corrected rays.
     * @param shared observations aligned with the last private step
     * @throws IllegalArgumentException if the temporary layer conflicts with a private observation */
    void overlay(Patch shared) {
        if (shared!=null) {
            for (int i=0;i<SIDE*SIDE;i++) if (shared.cells().charAt(i)!='?'
                    && personal.cells().charAt(i)!='?' && !personal.remembered(i))
                throw new IllegalArgumentException("Conflicting sight layers");
        }
        release=compose(personal.left(),personal.top(),personal,shared);
        projected=null;
    }

    /** Address a page using the maximum level stride.
     * @param x absolute column
     * @param y absolute row
     * @return unique page key */
    private static int key(int x,int y) { return y/EDGE*COLUMNS+x/EDGE; }

    /** Stop a copy at either the page boundary or the window edge.
     * @param col local column
     * @param x absolute column
     * @return first column after this segment */
    private static int end(int col,int x) { return Math.min(SIDE,col+EDGE-x%EDGE); }

    /** Address one cell within its page.
     * @param x absolute column
     * @param y absolute row
     * @return row-major offset */
    private static int offset(int x,int y) { return y%EDGE*EDGE+x%EDGE; }

    /** Copy personal values in page-sized row segments. Unmentioned step cells keep their old memory.
     * @param next complete mixed window or sparse personal observations
     * @param own true only for the personal layer */
    private void remember(Patch next,boolean own) {
        for (int row=0;row<SIDE;row++) {
            int y=next.top()+row;
            for (int col=0;col<SIDE;) {
                int x=next.left()+col;
                int key=key(x,y);
                int end=end(col,x);
                char[] page=pages.get(key);
                int offset=offset(x,y);
                for (;col<end;col++,offset++) {
                    int i=row*SIDE+col;
                    char symbol=next.cells().charAt(i);
                    if (symbol=='?') {
                        if (!own && page!=null) page[offset]='?';
                    } else if (own || next.remembered(i)) {
                        if (page==null) {
                            if (pages.size()==LIMIT) pages.pollFirstEntry();
                            page=new char[EDGE*EDGE];
                            Arrays.fill(page,'?');
                            pages.put(key,page);
                        }
                        page[offset]=symbol;
                    }
                }
            }
        }
    }

    /** Reframe locally without observing anything new.
     * @param centre camera or controlled position, null for the released origin
     * @return filtered projection or null without a baseline */
    public Patch window(Point centre) {
        if (release==null || centre==null) return release;
        return window(Patch.origin(centre.x(),release.width()),Patch.origin(centre.y(),release.height()));
    }

    /** Display an already aligned viewport.
     * @param left first column
     * @param top first row
     * @return current display window */
    Patch window(int left,int top) {
        if (left==release.left() && top==release.top()) return release;
        if (projected==null || projected.left()!=left || projected.top()!=top)
            projected=compose(left,top,release,null);
        return projected;
    }

    /** Read memory first, then overlay the authorised observations in absolute coordinates.
     * @param left first column
     * @param top first row
     * @param source current observation
     * @param shared matching borrowed observations for a personal step only
     * @return display patch */
    private Patch compose(int left,int top,Patch source,Patch shared) {
        var cells=new char[SIDE*SIDE];
        var grey=new BitSet();
        for (int row=0;row<SIDE;row++) {
            int y=top+row;
            for (int col=0;col<SIDE;) {
                int x=left+col;
                int end=end(col,x);
                char[] page=pages.get(key(x,y));
                int offset=offset(x,y);
                for (;col<end;col++,offset++) {
                    int i=row*SIDE+col;
                    int at=index(source,left+col,y);
                    char symbol=at<0?'?':source.cells().charAt(at);
                    boolean remembered=at>=0 && source.remembered(at);
                    if (shared!=null && (symbol=='?' || remembered) && shared.cells().charAt(i)!='?') {
                        symbol=shared.cells().charAt(i);
                        remembered=false;
                    }
                    if (symbol=='?' && page!=null) {
                        symbol=page[offset];
                        remembered=symbol!='?';
                    }
                    cells[i]=symbol;
                    if (remembered) grey.set(i);
                }
            }
        }
        return new Patch(left,top,new String(cells),ByteString.copyFrom(grey.toByteArray()),source.width(),source.height());
    }

    /** Locate a cell within a possibly shifted observation.
     * @param patch bounded observation
     * @param x absolute column
     * @param y absolute row
     * @return row-major offset or minus one outside */
    static int index(Patch patch,int x,int y) {
        int col=x-patch.left(),row=y-patch.top();
        return col>=0 && col<SIDE && row>=0 && row<SIDE?row*SIDE+col:-1;
    }
}
