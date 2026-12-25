package app.illustsort;

import android.database.Cursor;

/** A completed path-only move. Review/undo only if the exact same media row still matches. */
final class Move {
    final String key, from, to, name;
    final long size,time;
    long modified;
    String stamp;
    final boolean automatic;
    Photo current;

    Move(Cursor c) {
        key=c.getString(0); from=c.getString(1); to=c.getString(2); name=c.getString(3);
        size=c.getLong(4); time=c.getLong(5); modified=c.getLong(6); automatic=c.getInt(7)!=0;
        stamp=c.getString(8);
    }
    boolean matches(Photo p) {
        return p!=null && p.available && key.equals(p.key) && to.equals(p.path)
                && name.equals(p.name) && p.size==size &&
                (stamp!=null?stamp.equals(p.fingerprint()):p.modified==modified);
    }
}
