package org.jadv.server.content;

import com.google.protobuf.Struct;
import java.io.ByteArrayOutputStream;
import java.sql.SQLException;
import java.util.Base64;
import java.util.UUID;
import org.jadv.protocol.terrain.Texture;
import org.jadv.server.port.Transactions;

import static org.jadv.protocol.extension.Wizard.*;

/** Per-world, immutable content with an uploader declaration and exact byte identity. */
@lombok.RequiredArgsConstructor
public final class Textures {
    /** Persistent account database. */
    private final Transactions db;

    /**
     * @param key exact digest
     * @return previously accepted PNG, without private evidence
     */
    public String content(String key) {
        try {
            return db.transaction(connection->{
                try (var sql=connection.prepareStatement("SELECT content FROM game_world.texture WHERE digest=?")) {
                    sql.setString(1,key);
                    try (var rows=sql.executeQuery()) {
                        if (!rows.next()) throw new IllegalArgumentException("Textur nicht freigegeben.");
                        String content=rows.getString(1);
                        if (!key.equals(Texture.digest(Base64.getDecoder().decode(content))))
                            throw new IllegalStateException("Fehler im Bildbestand.");
                        return content;
                    }
                }
            });
        } catch (SQLException failure) { throw new IllegalStateException("Textur nicht verfügbar.",failure); }
    }

    /**
     * @param part session-local upload, cleared on every mode change
     * @param request bounded fragment or final declaration
     * @param author acting wizard
     * @param time server UTC milliseconds
     * @return acknowledged length or immutable digest
     */
    public Struct accept(ByteArrayOutputStream part,Struct request,UUID author,long time) {
        int position=index(request,"offset");
        if (position==0) part.reset();
        if (position!=part.size()) throw new IllegalArgumentException("Übertragung neu starten.");
        byte[] piece=Base64.getDecoder().decode(text(request,"bytes"));
        if (piece.length>2048 || piece.length+position>Texture.LIMIT)
            throw new IllegalArgumentException("Bild zu groß.");
        part.writeBytes(piece);
        if (!request.containsFields("digest")) return data("offset",part.size());
        byte[] bytes=part.toByteArray();
        part.reset();
        String key=Texture.digest(bytes);
        if (!key.equals(text(request,"digest"))) throw new IllegalArgumentException("Übertragung beschädigt.");
        String origin=text(request,"origin").strip();
        String rights=text(request,"rights");
        if (origin.length()<5 || origin.length()>240 || !rights.equals("own-game-transfer-cache"))
            throw new IllegalArgumentException("Herkunft und eigene Nutzungsrechte bestätigen.");
        var image=Texture.check(bytes);
        try {
            db.transaction(connection->{
                try (var check=connection.prepareStatement("SELECT author FROM game_world.texture WHERE digest=?")) {
                    check.setString(1,key);
                    try (var rows=check.executeQuery()) {
                        if (rows.next()) return null;
                    }
                }
                try (var sql=connection.prepareStatement("INSERT INTO game_world.texture VALUES(?,?,?,?,?,?,?,?)")) {
                    sql.setString(1,key);
                    sql.setObject(2,author);
                    sql.setLong(3,time);
                    sql.setString(4,origin);
                    sql.setString(5,rights);
                    sql.setInt(6,image.getWidth());
                    sql.setInt(7,image.getHeight());
                    sql.setString(8,Base64.getEncoder().encodeToString(bytes));
                    sql.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) {
            // The unique digest arbitrates concurrent inserts. Read only after rollback.
            if (!"23505".equals(failure.getSQLState()) || !content(key).equals(Base64.getEncoder().encodeToString(bytes)))
                throw new IllegalStateException("Bild nicht gespeichert.",failure);
        }
        return data("digest",key,"width",image.getWidth(),"height",image.getHeight());
    }
}
