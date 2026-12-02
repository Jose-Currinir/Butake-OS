package cl.butake.tv.inicio;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import java.util.Collections;
import java.util.List;

final class Media {
    private final Activity activity;
    private final MediaSessionManager manager;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private List<MediaController> controllers = Collections.emptyList();
    private MediaController selected;
    private boolean listening;
    // Si una app que sonaba se pausa sola justo después de abrirla desde Inicio, se le pide que siga.
    private String guardPackage;
    private long guardUntil;
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata metadata) { updateSelection(); }
        @Override public void onPlaybackStateChanged(PlaybackState state) { updateSelection(); }
        @Override public void onSessionDestroyed() { refresh(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener listener = this::setControllers;

    Media(Activity activity, Runnable changed) {
        this.activity = activity;
        this.changed = changed;
        manager = activity.getSystemService(MediaSessionManager.class);
    }

    boolean hasAccess() {
        return privileged() || activity.getSystemService(NotificationManager.class)
            .isNotificationListenerAccessGranted(component());
    }

    private boolean privileged() {
        return activity.checkSelfPermission("android.permission.MEDIA_CONTENT_CONTROL") == PackageManager.PERMISSION_GRANTED;
    }

    private ComponentName component() { return new ComponentName(activity, MediaListener.class); }

    void refresh() {
        if (!hasAccess()) return;
        ComponentName listenerComponent = privileged() ? null : component();
        try {
            if (!listening) {
                manager.addOnActiveSessionsChangedListener(listener, listenerComponent, main);
                listening = true;
            }
            setControllers(manager.getActiveSessions(listenerComponent));
        } catch (SecurityException revoked) {
            setControllers(Collections.emptyList());
        }
    }

    private void setControllers(List<MediaController> list) {
        for (MediaController controller : controllers) controller.unregisterCallback(callback);
        controllers = list == null ? Collections.emptyList() : list;
        for (MediaController controller : controllers) controller.registerCallback(callback, main);
        updateSelection();
    }

    void guardResume(String pkg) {
        MediaController controller = controllerFor(pkg);
        if (controller == null || !playing(controller)) return;
        guardPackage = pkg;
        guardUntil = android.os.SystemClock.elapsedRealtime() + 4000;
    }

    MediaController controllerFor(String pkg) {
        MediaController found = null;
        for (MediaController controller : controllers) {
            if (!pkg.equals(controller.getPackageName())) continue;
            if (playing(controller)) return controller;
            if (found == null) found = controller;
        }
        return found;
    }

    private void checkGuard() {
        if (guardPackage == null) return;
        if (android.os.SystemClock.elapsedRealtime() > guardUntil) { guardPackage = null; return; }
        MediaController controller = controllerFor(guardPackage);
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        if (state == null) return;
        int value = state.getState();
        if (value == PlaybackState.STATE_PAUSED || value == PlaybackState.STATE_STOPPED || value == PlaybackState.STATE_NONE) {
            guardPackage = null;
            controller.getTransportControls().play();
        }
    }

    private void updateSelection() {
        checkGuard();
        MediaController next = null;
        for (MediaController controller : controllers) {
            if (playing(controller)) { next = controller; break; }
            if (next == null || selected != null && controller.getSessionToken().equals(selected.getSessionToken())) next = controller;
        }
        selected = next;
        changed.run();
    }

    static boolean playing(MediaController controller) {
        return controller != null && controller.getPlaybackState() != null
            && controller.getPlaybackState().getState() == PlaybackState.STATE_PLAYING;
    }

    MediaController selected() { return selected; }

    static android.graphics.Bitmap artwork(MediaController controller) {
        if (controller == null) return null;
        MediaMetadata metadata = controller.getMetadata();
        if (metadata == null) return null;
        android.graphics.Bitmap cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (cover == null) cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (cover == null) cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return cover;
    }

    void pause(String pkg) {
        for (MediaController controller : controllers) {
            if (pkg.equals(controller.getPackageName()) && playing(controller)) controller.getTransportControls().pause();
        }
    }

    boolean command(int code) {
        if (selected == null) return false;
        guardPackage = null;
        MediaController.TransportControls controls = selected.getTransportControls();
        switch (code) {
            case android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (playing(selected)) controls.pause(); else controls.play();
                break;
            case android.view.KeyEvent.KEYCODE_MEDIA_NEXT: controls.skipToNext(); break;
            case android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS: controls.skipToPrevious(); break;
            case android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: controls.fastForward(); break;
            case android.view.KeyEvent.KEYCODE_MEDIA_REWIND: controls.rewind(); break;
            default: return false;
        }
        return true;
    }

    void close() {
        if (listening) manager.removeOnActiveSessionsChangedListener(listener);
        for (MediaController controller : controllers) controller.unregisterCallback(callback);
    }
}
