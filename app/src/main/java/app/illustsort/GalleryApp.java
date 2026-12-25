package app.illustsort;

import android.app.Application;

public final class GalleryApp extends Application {
    private Organizer organizer;
    @Override public void onCreate() {
        super.onCreate();
        organizer=new Organizer(this);
    }
    Organizer organizer() { return organizer; }
}
