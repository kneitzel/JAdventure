package de.jadventure.world;

import java.util.*;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Surface;
import org.jadv.protocol.Terrain;
import static de.jadventure.world.GroundDraft.*;

/** Append-only editing history. The instance never implicitly follows its templates. */
public final class Editions implements Terrain {
    /**
     * @param x local column
     * @param y local row
     * @param before previous visible symbol
     * @param after proposed visible symbol
     * @param inherited previous value came from the parent layer
     * @param clear remove this override
     */
    public record Delta(int x,int y,char before,char after,boolean inherited,boolean clear) {}

    /**
     * @param version global increasing version
     * @param target coordinates of the edits
     * @param author acting account
     * @param time server UTC milliseconds
     * @param description user explanation
     * @param changes exact comparison for this step
     */
    public record Revision(int version,Target target,UUID author,long time,String description,List<Delta> changes) {
        /** Freeze the comparison. */
        public Revision { changes=List.copyOf(changes); }
    }

    /** Durable ordering of versions, stable even when other families are added. */
    private final java.util.List<Surface> types=new ArrayList<>();

    @Override public Surface type(char symbol) {
        if (!Surface.dynamic(symbol)) return null;
        int i=symbol-Surface.FIRST;
        if (i>=types.size()) throw new IllegalArgumentException("Unbekannte Geländeversion.");
        return types.get(i);
    }

    /** @return ordered palette for privileged inspection */
    @Override public List<Surface> palette() { return List.copyOf(types); }

    /**
     * @param request metadata from the editor
     * @param save durable append operation
     * @return new version without changing any existing use
     */
    public Surface define(com.google.protobuf.Struct request,java.util.function.Consumer<Surface> save) {
        String id=org.jadv.protocol.Wizard.text(request,"id");
        int next=1+(int)types.stream().filter(t->t.id().equals(id)).count();
        var value=Surface.read(request,Surface.FIRST+types.size(),next);
        save.accept(value);
        register(value);
        return value;
    }

    /** @param type entry read in immutable creation order */
    void register(Surface type) {
        if (type.symbol()<Surface.FIRST+types.size() && type.equals(type(type.symbol()))) return;
        if (type.symbol()!=Surface.FIRST+types.size()) throw new IllegalStateException("Fehlende Geländeversion.");
        types.add(type);
    }

    /** Unmodified server world. */
    private final Terrain original;
    /** One sparse layer per target. */
    private final Map<Target,Map<Integer,Character>> layers=new EnumMap<>(Target.class);
    /** Persisted operations in order. */
    private final List<Revision> history=new ArrayList<>();
    /** Only live edits trigger personal visibility work. */
    private long generation;

    /** @param original unmodified reference map */
    Editions(Terrain original) {
        this(original,original.palette());
    }

    /** @param original underlying geometry
     * @param definitions complete registry for the view */
    private Editions(Terrain original,List<Surface> definitions) {
        this.original=original;
        for (var definition:definitions) register(definition);
        for (var target:Target.values()) layers.put(target,new HashMap<>());
    }

    @Override public int width() { return original.width(); }
    @Override public int height() { return original.height(); }
    @Override public List<Obstacle> obstacles() { return original.obstacles(); }
    @Override public long generation() { return generation+original.generation(); }
    @Override public char cell(double x,double y) {
        if (!(x>=0 && y>=0 && x<width() && y<height())) throw new IndexOutOfBoundsException("Geländefeld");
        var live=layers.get(Target.INSTANCE);
        if (!live.isEmpty()) {
            var value=live.get((int)y*width()+(int)x);
            if (value!=null) return value;
        }
        return original.cell(x,y);
    }

    /** @return latest global revision number */
    public int version() { return history.size(); }

    /**
     * @param number one-based revision
     * @return comparison and metadata
     */
    public Revision revision(int number) {
        if (number<1 || number>version()) throw new IllegalArgumentException("Unbekannte Version.");
        return history.get(number-1);
    }

    /**
     * @param target selected editing scope
     * @return local coordinates and concrete uses
     */
    public Scope scope(Target target) {
        boolean bridge=width()==4096;
        return switch (target) {
            case PART -> bridge ? new Scope(target,4,3,"Brücke · Karte bei 62/14 und 62/94")
                    : new Scope(target,width(),height(),"Wiese · Karte bei 0/0");
            case MAP -> new Scope(target,width(),height(),"Karte → Level "+(bridge?"Grenzland":"Drachenwiese"));
            case LEVEL -> new Scope(target,width(),height(),"Level → neue Instanzen");
            case INSTANCE -> new Scope(target,width(),height(),"Nur laufende Instanz");
        };
    }

    /**
     * @param target scope to inspect
     * @param x column
     * @param y row
     * @return resulting value including local overrides
     */
    public char read(Target target,int x,int y) {
        int columns=width(),rows=height();
        if (target==Target.PART && columns==4096) {
            var bounds=scope(target);
            columns=bounds.width();
            rows=bounds.height();
        }
        if (x<0 || y<0 || x>=columns || y>=rows) throw new IndexOutOfBoundsException("Geländefeld");
        if (target==Target.INSTANCE) return cell(x,y);
        var value=layers.get(target).get(y*width()+x);
        return value!=null?value:inherited(target,x,y);
    }

    /**
     * @param target layer whose own override is ignored
     * @param x column
     * @param y row
     * @return value inherited from the underlying template
     */
    private char inherited(Target target,int x,int y) {
        if (target==Target.LEVEL) return read(Target.MAP,x,y);
        if (target==Target.MAP) {
            if (width()!=4096) return read(Target.PART,x,y);
            if (x>=62 && x<=65 && (y>=14 && y<=16 || y>=94 && y<=96))
                return read(Target.PART,x-62,y>=94?y-94:y-14);
        }
        if (target==Target.PART && width()==4096) return '=';
        return original.cell(x,y);
    }

    /**
     * @param target scope receiving the new edit
     * @param c local cell
     * @param earlier intervening operation
     * @return whether that operation affected this field
     */
    private boolean overlaps(Target target,Cell c,Revision earlier) {
        Target source=earlier.target;
        if (target!=source && (target==Target.INSTANCE || source==Target.INSTANCE
                || source.ordinal()>target.ordinal())) return false;
        int x=c.x(),y=c.y();
        if (source==Target.PART && target!=source && width()==4096) {
            x-=62;
            y-=y>=94?94:14;
        }
        for (var d:earlier.changes) if (d.x==x && d.y==y) return true;
        return false;
    }

    /**
     * Prepare without writing. Restoring reverses the selected revision, keeping unrelated edits.
     * @param target chosen layer
     * @param base original revision observed by the author
     * @param cells requested replacements
     * @param restore revision to reverse, zero for ordinary changes
     * @param author current account
     * @param time server time
     * @param description publication note
     * @return complete effective change set
     */
    Revision prepare(Target target,int base,List<Cell> cells,int restore,UUID author,long time,String description) {
        if (base<0 || base>version() || description.isBlank() || description.length()>160)
            throw new IllegalArgumentException("Basis und Beschreibung (1–160 Zeichen) prüfen.");
        var clear=new HashSet<Long>();
        if (restore!=0) {
            var old=revision(restore);
            if (old.target!=target || restore>base) throw new IllegalArgumentException("Falsches Ziel.");
            base=restore;
            cells=new ArrayList<>();
            for (var d:old.changes) {
                var cell=new Cell(d.x,d.y,d.inherited?inherited(target,d.x,d.y):d.before);
                if (d.inherited) clear.add(cell.key());
                cells.add(cell);
            }
        }
        validate(scope(target),cells,c->BASIC.indexOf(c)>=0 || restore!=0 || type((char)c)!=null);
        var result=new ArrayList<Delta>();
        for (var c:cells) {
            for (int i=base;i<version();i++) if (overlaps(target,c,history.get(i)))
                throw new IllegalArgumentException("Konflikt bei "+c.x()+"/"+c.y()+" seit Version "+base);
            char before=read(target,c.x(),c.y());
            boolean inherited=!layers.get(target).containsKey(c.y()*width()+c.x());
            boolean remove=clear.contains(c.key());
            if (before!=c.value() || restore!=0 && inherited!=remove)
                result.add(new Delta(c.x(),c.y(),before,c.value(),inherited,remove));
        }
        if (result.isEmpty()) throw new IllegalArgumentException("Keine Änderung.");
        return new Revision(version()+1,target,author,time,description.strip(),result);
    }

    /**
     * @param revision committed step from the database, in version order
     */
    void publish(Revision revision) {
        if (revision.version!=version()+1) throw new IllegalStateException("Fehlende Kartenversion.");
        var layer=layers.get(revision.target);
        for (var d:revision.changes) {
            int key=d.y*width()+d.x;
            if (d.clear) layer.remove(key);
            else layer.put(key,d.after);
        }
        history.add(revision);
        if (revision.target==Target.INSTANCE) generation++;
    }

    /**
     * @param revision prepared change
     * @return detached view of the proposed live geometry or future level
     */
    Terrain preview(Revision revision) {
        var copy=new Editions(original,types);
        for (var target:Target.values()) copy.layers.get(target).putAll(layers.get(target));
        copy.publish(new Revision(1,revision.target,revision.author,revision.time,revision.description,revision.changes));
        if (revision.target==Target.INSTANCE) return copy;
        return copy.levelView();
    }

    /** @return an independent snapshot of the current level definition for a later run */
    public Terrain newInstance() {
        var copy=new Editions(original,types);
        for (var target:List.of(Target.PART,Target.MAP,Target.LEVEL)) copy.layers.get(target).putAll(layers.get(target));
        return copy.levelView();
    }

    /** @return composed level on a detached set of layers */
    private Terrain levelView() {
        var copy=this;
        return new Terrain() {
            @Override public List<Surface> palette() { return copy.palette(); }
            @Override public Surface type(char symbol) { return copy.type(symbol); }
            @Override public int width() { return copy.width(); }
            @Override public int height() { return copy.height(); }
            @Override public List<Obstacle> obstacles() { return copy.obstacles(); }
            @Override public char cell(double x,double y) {
                if (!(x>=0 && y>=0 && x<width() && y<height())) throw new IndexOutOfBoundsException("Geländefeld");
                return copy.read(Target.LEVEL,(int)x,(int)y);
            }
        };
    }

    /** @return resident base pages or one continuous map */
    public int resident() { return original instanceof ChunkMap chunks ? chunks.resident() : 1; }

    /** Direct-mapped opacity pages. Entries include the live terrain revision. */
    private final Opacity[] opacity=new Opacity[128];

    /**
     * @param x page column
     * @param y page row
     * @param generation terrain revision
     * @param rows bit masks, one per local row
     */
    private record Opacity(int x,int y,long generation,int[] rows) {}

    @Override public boolean opaque(int x,int y) {
        if (!(original instanceof ChunkMap)) return Terrain.super.opaque(x,y);
        int col=x>>>5,row=y>>>5,slot=(col+31*row)&127;
        var page=opacity[slot];
        long current=generation();
        if (page==null || page.x!=col || page.y!=row || page.generation!=current) {
            var bits=new int[32];
            for (int j=0;j<32;j++) for (int i=0;i<32;i++)
                if (Terrain.super.opaque(col*32+i,row*32+j)) bits[j]|=1<<i;
            opacity[slot]=page=new Opacity(col,row,current,bits);
        }
        return (page.rows[y&31]&(1<<(x&31)))!=0;
    }
}
