package cl.butake.tv.inicio;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.AtomicFile;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Inicio extends Activity {
    private static final int PICK_APK = 1, PICK_BACKGROUND = 2;
    private static final String ORIGINAL = "atacama", DARK = "dark", PHOTO = "photo";
    private static final String APK_TYPE = "application/vnd.android.package-archive";
    private static final String REMOTE = "cl.butake.remote", PLAY_STORE = "com.android.vending";
    private static final String STATUS_PATH = "/data/misc/butake/status.env";
    private static final String CREDIT = "Valle de la Luna · Diego Delso · CC BY-SA 4.0";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences appearance;
    private AtomicFile backgroundFile;
    private Profiles profiles;
    private Channels.Images images;
    private List<Channels.Row> contentRows = new ArrayList<>();
    private String contentSignature = "";
    private boolean loadingContent;
    private final ExecutorService contentWorker = Executors.newSingleThreadExecutor();
    private LinearLayout searchEntry, profileEntry;
    private Profiles.Avatar profileAvatar;
    private TextView profileLabel;
    private FrameLayout home;
    private ImageView landscape, blurred, musicBackdrop;
    private TextView credit, clock, heroTitle, heroDetail, notice;
    private LinearLayout grid, topShelf, heroMedia, controlMedia;
    private NowPlaying heroPlayer, controlPlayer;
    private Slider brightnessSlider, volumeSlider;
    private static final int MIN_BRIGHTNESS = 10;
    private LinearLayout controlEntry;
    private View mark, topFade;
    private long lastPlayingAt;
    private final List<String> favoritesShown = new ArrayList<>();
    private static final long RECENT_PLAYBACK = 10 * 60 * 1000L;
    private ScrollView scroll;
    private Overlay overlay;
    private Tasks tasks;
    private Media media;
    private MediaController scanning;
    private List<Apps.Entry> apps = new ArrayList<>();
    private final Map<String, View> cards = new LinkedHashMap<>();
    private final List<List<View>> focusRows = new ArrayList<>();
    private View first;
    private volatile boolean importingPhoto;
    private boolean loadingApps, appsDirty, gridExpanded, switcherOpen, searchOpen;
    private boolean touchTracking, fastNavigation, pointerFocus;
    private long lastWheel;
    private List<String> draftOrder;
    private String movingPackage;
    private String selectedCard;
    private int backgroundGeneration, artworkGeneration;
    private Bitmap lastArtwork;
    private String artworkKey;
    private float startX, startY;
    private long touchStart, lastHome;
    private int hoverEdge;
    private final Runnable saveFocus = () -> appearance.edit().putString("focus", selectedCard).apply();
    private final Runnable edgeAction = () -> {
        if (hasWindowFocus() && !overlay.open() && hoverEdge != 0) showControl();
    };
    private final Runnable hideNotice = () -> {
        if (notice == null) return;
        TextView shown = notice;
        notice = null;
        shown.animate().alpha(0).setDuration(Motion.duration(150)).withEndAction(() -> home.removeView(shown));
    };

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { reloadApps(); }
    };
    private final BroadcastReceiver time = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateClock(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        appearance = getSharedPreferences("appearance", MODE_PRIVATE);
        profiles = new Profiles(appearance);
        backgroundFile = Profiles.backgroundFile(getFilesDir(), profiles.current());
        configureScreensaver();
        updater = new Updater(this, appearance);
        String startProfile = profiles.current();
        worker.execute(() -> migrateGallery(startProfile));
        images = new Channels.Images(this);
        tasks = new Tasks(this, appearance);
        media = new Media(this, this::refreshMedia);
        selectedCard = appearance.getString("focus", null);
        buildHome();
        IntentFilter appChanges = new IntentFilter();
        appChanges.addAction(Intent.ACTION_PACKAGE_ADDED);
        appChanges.addAction(Intent.ACTION_PACKAGE_REMOVED);
        appChanges.addAction(Intent.ACTION_PACKAGE_CHANGED);
        appChanges.addDataScheme("package");
        registerReceiver(packages, appChanges);
        registerReceiver(time, new IntentFilter(Intent.ACTION_TIME_TICK));
        reloadApps();
        resolveGsf();
        enableDockOnce();
        handleAction(getIntent());
    }

    /** En la imagen del sistema (app privilegiada) la barra del mouse viene activada; solo una vez, para respetar si se apaga. */
    private void enableDockOnce() {
        if (appearance.getBoolean("dockAuto", false)) return;
        if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        try {
            android.content.ContentResolver resolver = getContentResolver();
            String component = new android.content.ComponentName(this, Dock.class).flattenToString();
            String enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || enabled.isEmpty()) enabled = component;
            else if (!enabled.contains(component)) enabled = enabled + ":" + component;
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, enabled);
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            appearance.edit().putBoolean("dockAuto", true).apply();
        } catch (SecurityException denied) { /* Sin permiso: se activa desde el Centro de control. */ }
    }

    @Override protected void onResume() {
        super.onResume();
        Dock.setLauncherVisible(true);
        home.post(rotateTick);
        home.postDelayed(this::checkUpdates, 4000);
        media.refresh();
        updateClock();
        reloadContent();
        if (!overlay.open()) {
            View play = heroMedia == null || heroMedia.getVisibility() != View.VISIBLE ? null : heroPlayer.playPause;
            if (Media.playing(media.selected()) && play != null) {
                restoreFocus(true);
                play.requestFocus();
            } else {
                // Volver a Inicio siempre deja la fila de arriba: la última tarjeta si estaba ahí, si no la primera.
                View last = cards.get(selectedCard);
                if (last != null && !focusRows.isEmpty() && focusRows.get(0).contains(last)) last.requestFocus();
                else restoreFocus(true);
            }
        }
        Motion.enter(home, 300, 1.03f, 0, 0, Motion.EASE_OUT);
        // Guía de primer arranque: si está abierta se actualiza (se vuelve de Ajustes); si no, se ofrece.
        home.removeCallbacks(offerWelcome);
        if (welcomeSteps != null) renderWelcome(false);
        else home.postDelayed(offerWelcome, 900);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_HOME)) {
            homePressed();
        }
        handleAction(intent);
    }

    @Override protected void onStop() {
        // Ken Burns no corre mientras otra app está delante: ahorra CPU en el PC de la TV.
        landscape.animate().cancel();
        super.onStop();
    }

    @Override protected void onRestart() {
        super.onRestart();
        if (landscape.getDrawable() != null) animateLandscape();
    }

    @Override protected void onPause() {
        Dock.setLauncherVisible(false);
        home.removeCallbacks(offerWelcome);
        home.removeCallbacks(refreshWelcome);
        home.removeCallbacks(tickWelcome);
        home.removeCallbacks(rotateTick);
        home.removeCallbacks(saveFocus);
        saveFocus.run();
        super.onPause();
    }

    @Override protected void onDestroy() {
        home.removeCallbacks(edgeAction);
        home.removeCallbacks(hideNotice);
        home.removeCallbacks(offerWelcome);
        home.removeCallbacks(refreshWelcome);
        home.removeCallbacks(tickWelcome);
        unregisterReceiver(packages);
        unregisterReceiver(time);
        media.close();
        images.close();
        contentWorker.shutdownNow();
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) {
            if (home != null) home.removeCallbacks(edgeAction);
            hoverEdge = 0;
            return;
        }
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.hide(WindowInsets.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private void buildHome() {
        home = new FrameLayout(this) {
            @Override protected boolean dispatchHoverEvent(MotionEvent event) {
                pointerFocus = true;
                if (overlay != null && !overlay.open()) trackEdgeHover(event);
                return super.dispatchHoverEvent(event);
            }
        };
        home.setBackground(Theme.gradient(this, 0xff16181c, Theme.BACKGROUND, 0));
        landscape = backgroundLayer();
        musicBackdrop = backgroundLayer();
        // Ojo: ImageView.setAlpha(int) es la transparencia de la imagen, no de la vista. Siempre usar float.
        musicBackdrop.setAlpha(0f);
        blurred = backgroundLayer();
        blurred.setAlpha(0f);
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x20000000, 0x08000000, 0x66000000, 0xe6000000}));
        home.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout foreground = new FrameLayout(this);
        // Las pastillas de la barra crecen y proyectan sombra al enfocarse: sin esto se cortaban contra el borde de la
        // barra (el reloj quedaba con la punta derecha recta y un rectángulo gris de sombra).
        foreground.setClipChildren(false);
        foreground.setClipToPadding(false);
        home.setClipChildren(false);
        home.addView(foreground, new FrameLayout.LayoutParams(-1, -1));
        scroll = new GridScroller(this);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setPadding(dp(Theme.SAFE_X), 0, dp(Theme.SAFE_X), 0);
        foreground.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        grid = column();
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));

        // Al bajar a la grilla, las filas pasan por debajo de este degradado y no chocan con el reloj.
        topFade = new View(this);
        topFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xe6000000, 0x99000000, 0x00000000}));
        topFade.setAlpha(0f);
        foreground.addView(topFade, new FrameLayout.LayoutParams(-1, dp(Theme.SAFE_Y + 84), Gravity.TOP));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.butake);
        logo.setAlpha(.6f);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        mark = logo;
        bar.addView(logo, new LinearLayout.LayoutParams(dp(28), dp(28)));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));
        bar.addView(buildSearchEntry());
        LinearLayout.LayoutParams pillGap = new LinearLayout.LayoutParams(-2, -2);
        pillGap.setMarginStart(dp(6));
        bar.addView(buildProfileEntry(), pillGap);
        bar.addView(buildControlEntry(), new LinearLayout.LayoutParams(pillGap));
        linkBar();
        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        barParams.setMargins(dp(Theme.SAFE_X), dp(Theme.SAFE_Y - 6), dp(Theme.SAFE_X - 14), 0);
        foreground.addView(bar, barParams);

        credit = text(CREDIT, Theme.CREDIT, Theme.TEXT_TERTIARY, false);
        // Bajo la barra superior, a la derecha: abajo tapaba la fila de apps que asoma en el borde.
        FrameLayout.LayoutParams creditParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        creditParams.setMargins(0, dp(Theme.SAFE_Y + 44), dp(Theme.SAFE_X), 0);
        home.addView(credit, creditParams);
        overlay = new Overlay(this, home, foreground, this::updateBlur);
        setContentView(home);
        applyBackground(appearance.getString(profiles.key("background"), ORIGINAL));
        home.post(this::renderGrid);
    }

    /** Reloj arriba a la derecha que también es la puerta al Centro de control (D-pad arriba desde Inicio). */
    private View buildControlEntry() {
        Glyph icon = new Glyph(this, "settings");
        clock = text("", Theme.CLOCK, Theme.TEXT_PRIMARY, true);
        controlEntry = barPill(icon, 18, clock, "Centro de control", this::showControl);
        return controlEntry;
    }

    /** Buscar siempre a mano: pastilla en la barra superior (y la tecla de búsqueda del mando). */
    private View buildSearchEntry() {
        searchEntry = barPill(new Glyph(this, "search"), 20, text("Buscar", Theme.ROW - 1, Theme.TEXT_PRIMARY, true),
            "Buscar", this::showSearch);
        return searchEntry;
    }

    /** Perfil en uso: inicial en un círculo de color y el nombre. Abre el selector de perfiles. */
    private View buildProfileEntry() {
        profileAvatar = new Profiles.Avatar(this);
        profileLabel = text("", Theme.ROW - 1, Theme.TEXT_PRIMARY, true);
        profileEntry = barPill(profileAvatar, 26, profileLabel, "Perfil", this::showProfiles);
        bindProfileEntry();
        return profileEntry;
    }

    private void bindProfileEntry() {
        if (profileEntry == null) return;
        String id = profiles.current();
        profileAvatar.bind(profiles.name(id), profiles.color(id));
        profileLabel.setText(profiles.name(id));
        profileEntry.setContentDescription("Perfil: " + profiles.name(id));
    }

    /** Pastilla de la barra superior: transparente en reposo, blanca con texto oscuro al enfocarse. */
    private LinearLayout barPill(View icon, int iconSize, TextView label, String description, Runnable action) {
        LinearLayout entry = new LinearLayout(this);
        entry.setGravity(Gravity.CENTER_VERTICAL);
        entry.setPadding(dp(14), dp(7), dp(16), dp(7));
        entry.setMinimumHeight(dp(40));
        entry.setId(View.generateViewId());
        entry.setFocusable(true);
        entry.setClickable(true);
        entry.setDefaultFocusHighlightEnabled(false);
        entry.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        entry.setContentDescription(description);
        icon.setAlpha(.8f);
        entry.addView(icon, new LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)));
        label.setShadowLayer(dp(6), 0, dp(2), Theme.SHADOW);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
        labelParams.setMarginStart(dp(9));
        entry.addView(label, labelParams);
        entry.setOnClickListener(view -> {
            Motion.press(entry, 1.06f);
            action.run();
        });
        entry.setNextFocusUpId(entry.getId());
        entry.setOnFocusChangeListener((view, focused) -> {
            entry.setBackground(focused ? Theme.round(this, Theme.GLASS_FILL_FOCUSED, Theme.PILL) : null);
            label.setTextColor(focused ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
            label.setShadowLayer(focused ? 0 : dp(6), 0, focused ? 0 : dp(2), Theme.SHADOW);
            icon.setAlpha(focused ? 1f : .8f);
            icon.invalidate();
            entry.animate().cancel();
            entry.animate().scaleX(focused ? 1.06f : 1).scaleY(focused ? 1.06f : 1)
                .translationZ(focused ? dp(10) : 0)
                .setDuration(Motion.duration(focused ? 240 : 160))
                .setInterpolator(focused ? Motion.SPRING : Motion.EASE_OUT);
        });
        return entry;
    }

    /** Las tres pastillas de arriba en una fila: Buscar, Perfil y Reloj, de izquierda a derecha. */
    private void linkBar() {
        View[] bar = {searchEntry, profileEntry, controlEntry};
        for (int i = 0; i < bar.length; i++) {
            bar[i].setNextFocusLeftId(bar[Math.max(0, i - 1)].getId());
            bar[i].setNextFocusRightId(bar[Math.min(bar.length - 1, i + 1)].getId());
        }
    }

    private boolean inBar(View view) {
        return view != null && (view == searchEntry || view == profileEntry || view == controlEntry);
    }

    private ImageView backgroundLayer() {
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        home.addView(image, new FrameLayout.LayoutParams(-1, -1));
        return image;
    }

    private void reloadApps() {
        if (loadingApps) { appsDirty = true; return; }
        loadingApps = true;
        worker.execute(() -> {
            List<Apps.Entry> loaded = Apps.load(getPackageManager(), getPackageName());
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                apps = loaded;
                loadingApps = false;
                if (draftOrder == null) renderGrid();
                if (appsDirty) { appsDirty = false; reloadApps(); }
            });
        });
    }

    private void renderGrid() {
        if (home.getWidth() == 0) return;
        grid.removeAllViews();
        cards.clear();
        focusRows.clear();
        first = null;
        int gap = dp(Theme.GAP);
        int width = Math.max(dp(38), (home.getWidth() - dp(Theme.SAFE_X * 2) - gap * 4) / 5);
        LinearLayout hero = column();
        topShelf = hero;
        hero.setGravity(Gravity.BOTTOM);
        hero.setPadding(0, dp(58), 0, dp(20));
        heroTitle = text("Google Play", Theme.HERO, Theme.TEXT_PRIMARY, true);
        heroTitle.setShadowLayer(dp(8), 0, dp(2), Theme.SHADOW);
        heroDetail = text("Descubre apps y juegos para tu TV", Theme.SUBTITLE, Theme.TEXT_SECONDARY, false);
        hero.addView(heroTitle);
        addSpaced(hero, heroDetail, 4);
        heroMedia = column();
        heroMedia.setClipChildren(false);
        heroMedia.setVisibility(View.GONE);
        heroPlayer = new NowPlaying(this, true, mediaActions);
        heroMedia.addView(heroPlayer, new LinearLayout.LayoutParams(Math.min(dp(720), home.getWidth() * 62 / 100), -2));
        hero.setClipChildren(false);
        hero.addView(heroMedia);
        grid.addView(hero, new LinearLayout.LayoutParams(-1, home.getHeight() * 59 / 100));

        List<Apps.Entry> ordered = sortedApps();
        List<Apps.Entry> favorites = new ArrayList<>();
        List<Apps.Entry> television = new ArrayList<>(), phone = new ArrayList<>();
        List<String> pinned = preferenceList("favorites");
        List<String> excluded = preferenceList("unfavorites");
        for (String pkg : pinned) {
            Apps.Entry entry = findApp(pkg);
            if (entry != null && favorites.size() < 2 && ordered.remove(entry)) favorites.add(entry);
        }
        for (Apps.Entry entry : new ArrayList<>(ordered)) {
            if (favorites.size() >= 2) break;
            if (entry.television && !excluded.contains(entry.pkg)) {
                favorites.add(entry);
                ordered.remove(entry);
            }
        }
        for (Apps.Entry entry : ordered) (entry.television ? television : phone).add(entry);

        favoritesShown.clear();
        for (Apps.Entry entry : favorites) favoritesShown.add(entry.pkg);
        LinearLayout row = newRow();
        addCard(row, "play", "Google Play", "Descubre apps y juegos para tu TV", null, width, true, this::openPlayStore);
        addCard(row, "remote", "Mandos", "Usa tu iPhone o Android como mando", null, width, true, this::openRemote);
        addCard(row, "settings", "Ajustes", "Red, pantalla, cuentas y más", null, width, true,
            () -> open(new Intent(Settings.ACTION_SETTINGS)));
        for (Apps.Entry entry : favorites) addAppCard(row, entry, width, true);
        addContentRows();
        if (!contentRows.isEmpty() && !television.isEmpty()) {
            addSpaced(grid, sectionTitle("Tus apps"), 22);
        }
        addAppRows(television, width);
        if (!phone.isEmpty()) {
            addSpaced(grid, sectionTitle("Apps de teléfono"), 22);
            addAppRows(phone, width);
        }
        if (favorites.isEmpty() && television.isEmpty() && phone.isEmpty()) {
            LinearLayout empty = newRow();
            addCard(empty, "empty", "Instala apps desde Google Play", "", null, width, false, this::openPlayStore);
        }
        View room = new View(this);
        grid.addView(room, new LinearLayout.LayoutParams(-1, home.getHeight() * 58 / 100));
        linkRows();
        refreshMedia();
        if (movingPackage != null) {
            for (Map.Entry<String, View> card : cards.entrySet()) {
                card.getValue().setAlpha(card.getKey().equals(movingPackage) ? 1f : .45f);
            }
        }
        dimLowerRows(gridExpanded ? 1f : .4f, false);
        if (!overlay.open()) restoreFocus(false);
    }

    private final NowPlaying.Actions mediaActions = new NowPlaying.Actions() {
        @Override public void command(int key) { media.command(key); }
        @Override public void focused(NowPlaying player) { if (player == heroPlayer) focusTopShelf(); }
        @Override public void scan(int key) {
            scanning = media.selected();
            media.command(key);
        }
        @Override public void openPlayer() {
            MediaController controller = media.selected();
            if (controller == null) return;
            overlay.closeAll();
            Apps.Entry entry = findApp(controller.getPackageName());
            if (entry != null) launch(entry, null);
            else if (!sendSessionActivity(controller, ActivityOptions.makeBasic())) {
                notifyUser("Esta opción no está disponible.");
            }
        }
    };

    private TextView sectionTitle(String title) {
        TextView label = text(title, Theme.SECTION, Theme.TEXT_SECONDARY, true);
        label.setSingleLine();
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setShadowLayer(dp(6), 0, dp(1), Theme.SHADOW);
        label.setAccessibilityHeading(true);
        return label;
    }

    /** Filas de contenido (Seguir viendo y canales de vista previa), con el mismo motor de foco que las apps. */
    private void addContentRows() {
        if (contentRows.isEmpty()) return;
        int gap = dp(Theme.GAP);
        int width = Math.max(dp(60), (home.getWidth() - dp(Theme.SAFE_X * 2) - gap * 3) / 4);
        for (int r = 0; r < contentRows.size(); r++) {
            Channels.Row data = contentRows.get(r);
            LinearLayout section = column();
            section.setClipChildren(false);
            section.setClipToPadding(false);
            section.addView(sectionTitle(data.title));
            RowScroller scroller = new RowScroller(this);
            LinearLayout row = new LinearLayout(this);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            scroller.addView(row, new FrameLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.topMargin = dp(12);
            section.addView(scroller, rowParams);
            addSpaced(grid, section, r == 0 ? 22 : 10);
            focusRows.add(new ArrayList<>());
            for (Channels.Program program : data.items) addContentCard(row, scroller, data, program, width);
        }
    }

    private void addContentCard(LinearLayout row, RowScroller scroller, Channels.Row data,
                                Channels.Program program, int width) {
        String id = "contenido:" + data.key + ":" + program.id;
        Apps.Entry source = findApp(program.pkg);
        android.graphics.drawable.Drawable icon = source != null ? source.icon : null;
        if (icon == null) {
            try { icon = getPackageManager().getApplicationIcon(program.pkg); }
            catch (android.content.pm.PackageManager.NameNotFoundException missing) {
                icon = getPackageManager().getDefaultActivityIcon();
            }
        }
        AppCard[] holder = new AppCard[1];
        AppCard card = new AppCard(this, program.title, icon, null, null, width, false,
            () -> openProgram(program, holder[0]), view -> {
                scroller.reveal(view, dp(Theme.GAP), fastNavigation);
                focusCard(id, program.title, program.source, false);
            }, () -> fastNavigation);
        holder[0] = card;
        card.setDetail(program.source);
        card.setContentDescription(program.title + ", " + program.source);
        card.setId(View.generateViewId());
        Bitmap cached = images.cached(program.image);
        if (cached != null) card.setArtwork(cached, false);
        else images.load(program.image, Math.round(width * 1.12f), bitmap -> card.setArtwork(bitmap, true));
        List<View> views = focusRows.get(focusRows.size() - 1);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        if (!views.isEmpty()) params.setMarginStart(dp(Theme.GAP));
        row.addView(card, params);
        views.add(card);
        cards.put(id, card);
    }

    private void openProgram(Channels.Program program, View origin) {
        Intent intent = program.intent(getPackageManager());
        if (intent == null) { notifyUser("Esta opción no está disponible."); return; }
        tasks.record(program.pkg);
        ActivityOptions options = origin == null || origin.getWidth() == 0 ? ActivityOptions.makeBasic()
            : ActivityOptions.makeScaleUpAnimation(origin, 0, 0, origin.getWidth(), origin.getHeight());
        try { startActivity(intent, options.toBundle()); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            notifyUser("Esta opción no está disponible.");
        }
    }

    /** Lee las filas de contenido en segundo plano; solo redibuja si cambió algo (sin parpadeo al volver). */
    private void reloadContent() {
        if (loadingContent) return;
        loadingContent = true;
        contentWorker.execute(() -> {
            List<Channels.Row> loaded;
            try { loaded = Channels.load(this); }
            catch (RuntimeException failed) { loaded = new ArrayList<>(); }
            List<Channels.Row> result = loaded;
            runOnUiThread(() -> {
                loadingContent = false;
                if (isDestroyed()) return;
                String signature = Channels.signature(result);
                if (signature.equals(contentSignature)) return;
                contentSignature = signature;
                contentRows = result;
                if (draftOrder == null) renderGrid();
            });
        });
    }

    /** Fila de la grilla (hijo directo de grid) que contiene la vista: la sección completa en el contenido. */
    private View sectionOf(View view) {
        View current = view;
        while (current != null && current.getParent() != grid) {
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return current == null ? view : current;
    }

    private int rowOf(View view) {
        for (int y = 0; y < focusRows.size(); y++) if (focusRows.get(y).contains(view)) return y;
        return -1;
    }

    /** Al subir o bajar se va a la tarjeta que queda más cerca en pantalla (las filas tienen anchos distintos). */
    private View nearest(List<View> row, View from) {
        int[] location = new int[2];
        from.getLocationOnScreen(location);
        float center = location[0] + from.getWidth() * from.getScaleX() / 2f;
        View best = row.get(0);
        float distance = Float.MAX_VALUE;
        for (View candidate : row) {
            candidate.getLocationOnScreen(location);
            float gap = Math.abs(location[0] + candidate.getWidth() / 2f - center);
            if (gap < distance) { distance = gap; best = candidate; }
        }
        return best;
    }

    /**
     * Piezas del sistema que traen ícono de teléfono pero no sirven como app en la TV: el servicio del control remoto
     * de Google TV (solo su pantalla de ajustes), Contactos y el ecualizador de LineageOS (Butake trae el suyo).
     */
    private static final java.util.Set<String> HIDDEN_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
        "com.google.android.tv.remote.service", "com.android.contacts", "org.lineageos.audiofx"));

    private List<Apps.Entry> sortedApps() {
        List<Apps.Entry> ordered = new ArrayList<>(apps);
        ordered.removeIf(entry -> PLAY_STORE.equals(entry.pkg) || REMOTE.equals(entry.pkg)
            || "com.android.tv.settings".equals(entry.pkg) || "com.android.settings".equals(entry.pkg)
            || HIDDEN_APPS.contains(entry.pkg));
        List<String> order = draftOrder == null ? preferenceList("order") : draftOrder;
        ordered.sort(java.util.Comparator.comparingInt(entry -> order.contains(entry.pkg) ? order.indexOf(entry.pkg) : Integer.MAX_VALUE));
        return ordered;
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        addSpaced(grid, row, 8);
        focusRows.add(new ArrayList<>());
        return row;
    }

    private void addAppRows(List<Apps.Entry> entries, int width) {
        LinearLayout row = null;
        for (int index = 0; index < entries.size(); index++) {
            if (index % 5 == 0) row = newRow();
            addAppCard(row, entries.get(index), width, false);
        }
    }

    private void addAppCard(LinearLayout row, Apps.Entry entry, int width, boolean top) {
        addCard(row, entry.pkg, entry.title, "", entry, width, top, () -> launch(entry, cards.get(entry.pkg)));
    }

    private final Map<String, android.graphics.drawable.Drawable> systemBanners = new java.util.HashMap<>();

    /**
     * Tarjeta de Ajustes al estilo de la de Mandos: fondo grafito, ícono en un cuadrado de color, nombre y detalle.
     * El banner oficial de Ajustes de TV es solo un engranaje y no se entendía sin enfocarlo.
     */
    private android.graphics.drawable.Drawable settingsBanner() {
        int w = 640, h = 360;
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xff26292d);
        canvas.drawRect(0, 0, w, h, paint);
        float box = 180, left = 44, top = (h - box) / 2f;
        paint.setColor(0xff2a8c86);
        canvas.drawRoundRect(left, top, left + box, top + box, 30, 30, paint);
        Glyph gear = new Glyph(this, "gear");
        int g = 108;
        gear.measure(View.MeasureSpec.makeMeasureSpec(g, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(g, View.MeasureSpec.EXACTLY));
        gear.layout(0, 0, g, g);
        canvas.save();
        canvas.translate(left + (box - g) / 2f, top + (box - g) / 2f);
        gear.draw(canvas);
        canvas.restore();
        Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
        title.setColor(0xffffffff);
        title.setTextSize(78);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        float textX = left + box + 34;
        canvas.drawText("Ajustes", textX, h / 2f + 14, title);
        Paint detail = new Paint(Paint.ANTI_ALIAS_FLAG);
        detail.setColor(0xb3ffffff);
        detail.setTextSize(30);
        detail.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        canvas.drawText("Red · Pantalla · Cuentas", textX + 3, h / 2f + 60, detail);
        return new BitmapDrawable(getResources(), bitmap);
    }

    private android.graphics.drawable.Drawable systemBanner(String id) {
        if ("settings".equals(id)) {
            if (!systemBanners.containsKey("butake:settings")) systemBanners.put("butake:settings", settingsBanner());
            return systemBanners.get("butake:settings");
        }
        String pkg = "play".equals(id) ? PLAY_STORE : "remote".equals(id) ? REMOTE
            : "settings".equals(id) ? "com.android.tv.settings" : null;
        if (pkg == null) return null;
        if (systemBanners.containsKey(pkg)) return systemBanners.get(pkg);
        android.graphics.drawable.Drawable banner = null;
        android.content.pm.PackageManager pm = getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (launch != null) {
            android.content.pm.ResolveInfo info = pm.resolveActivity(launch, 0);
            if (info != null) banner = info.activityInfo.loadBanner(pm);
        }
        if (banner == null) {
            try { banner = pm.getApplicationBanner(pkg); }
            catch (android.content.pm.PackageManager.NameNotFoundException missing) { /* Sin la app. */ }
        }
        systemBanners.put(pkg, banner);
        return banner;
    }

    private void addCard(LinearLayout row, String id, String title, String detail, Apps.Entry entry,
                         int width, boolean top, Runnable action) {
        // Tarjetas del sistema: usan el banner oficial de Android TV de cada app (como Google TV); si no hay, el ícono de línea.
        android.graphics.drawable.Drawable official = entry == null ? systemBanner(id) : null;
        AppCard card = new AppCard(this, title, entry == null ? null : entry.icon,
            entry == null ? official : entry.banner,
            entry == null && official == null ? new Glyph(this, "empty".equals(id) ? "play" : id) : null, width, entry != null && !entry.television,
            action, view -> focusCard(id, title, detail, top), () -> fastNavigation);
        card.setId(View.generateViewId());
        if (entry != null) {
            card.setOnLongClickListener(view -> { editApp(entry); return true; });
            card.setOnContextClickListener(view -> { editApp(entry); return true; });
        }
        List<View> views = focusRows.get(focusRows.size() - 1);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        if (!views.isEmpty()) params.setMarginStart(dp(Theme.GAP));
        row.addView(card, params);
        views.add(card);
        cards.put(id, card);
        if (first == null) first = card;
    }

    private void linkRows() {
        for (int y = 0; y < focusRows.size(); y++) {
            List<View> row = focusRows.get(y);
            for (int x = 0; x < row.size(); x++) {
                View view = row.get(x);
                view.setNextFocusLeftId(row.get(Math.max(0, x - 1)).getId());
                view.setNextFocusRightId(row.get(Math.min(row.size() - 1, x + 1)).getId());
                view.setNextFocusUpId(y == 0 ? view.getId() : at(focusRows.get(y - 1), x).getId());
                view.setNextFocusDownId(y + 1 == focusRows.size() ? view.getId() : at(focusRows.get(y + 1), x).getId());
            }
        }
        linkMedia();
    }

    private static View at(List<View> row, int column) { return row.get(Math.min(column, row.size() - 1)); }

    private void focusCard(String id, String title, String detail, boolean top) {
        selectedCard = id;
        home.removeCallbacks(saveFocus);
        home.postDelayed(saveFocus, 320);
        // Con mouse, pasar el puntero solo resalta: no reorganiza la pantalla ni esconde la música.
        if (pointerFocus) {
            if (!top) dimLowerRows(1f, true);
            if (top && !gridExpanded && heroMedia.getVisibility() != View.VISIBLE) {
                heroTitle.setText(title);
                heroDetail.setText(detail);
                heroDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
            }
            return;
        }
        setExpanded(!top);
        if (top) {
            heroTitle.setText(title);
            heroDetail.setText(detail);
            heroDetail.setVisibility(detail.isEmpty() || heroMedia.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            Motion.enter(heroTitle, 450, 1, 0, dp(8), Motion.EASE_IN_OUT);
        }
        View focused = cards.get(id);
        if (focused != null) focused.post(() -> {
            if (!focused.hasFocus()) return;
            int y = sectionOf(focused).getTop();
            // La fila enfocada queda a un tercio de la altura: la de arriba (por ejemplo la principal) asoma bajo la
            // barra y se sabe dónde se está.
            int offset = top ? 0 : Math.max(0, y - home.getHeight() * 34 / 100);
            ((GridScroller) scroll).align(offset, fastNavigation);
            if (!top) fitRows(offset);
        });
    }

    /** Estado de la pantalla: arriba (Top Shelf nítido) o abajo (grilla sobre fondo desenfocado). */
    private void setExpanded(boolean expanded) {
        boolean top = !expanded;
        boolean changed = gridExpanded != expanded;
        gridExpanded = expanded;
        if (changed) {
            topFade.animate().cancel();
            topFade.animate().alpha(top ? 0f : 1f).setDuration(Motion.duration(320)).setInterpolator(Motion.EASE_OUT);
            mark.animate().cancel();
            mark.animate().alpha(top ? .6f : 0f).setDuration(Motion.duration(320)).setInterpolator(Motion.EASE_OUT);
            topShelf.animate().cancel();
            topShelf.animate().alpha(top ? 1 : 0)
                .translationY(top || !Motion.enabled() ? 0 : -dp(40))
                .setDuration(Motion.duration(420)).setInterpolator(Motion.EASE_OUT).withLayer();
            dimLowerRows(top ? .4f : 1f, true);
            // El crédito de la foto se ve con el paisaje nítido; en la grilla no tapa las tarjetas.
            credit.animate().cancel();
            credit.animate().alpha(top ? 1f : 0f).setDuration(Motion.duration(320)).setInterpolator(Motion.EASE_OUT);
        } else if (!top) {
            topFade.setAlpha(1f);
            mark.setAlpha(0f);
            topShelf.setAlpha(0f);
            topShelf.setTranslationY(Motion.enabled() ? -dp(40) : 0);
            credit.setAlpha(0f);
        }
        updateBlur();
    }

    /** En la grilla, las filas que quedarían bajo la barra superior se desvanecen: no chocan con el reloj. */
    private void fitRows(int offset) {
        int limit = dp(Theme.SAFE_Y + 52);
        for (int i = 1; i < grid.getChildCount(); i++) {
            View child = grid.getChildAt(i);
            // Completa si queda bajo la barra; asomando (tenue) si al menos su parte de abajo se ve; si no, oculta.
            float alpha = child.getTop() - offset >= limit ? 1f
                : child.getBottom() - offset > limit + dp(48) ? .45f : 0f;
            if (child.getAlpha() == alpha) continue;
            child.animate().cancel();
            child.animate().alpha(alpha).setDuration(Motion.duration(alpha == 0 ? 160 : 260))
                .setInterpolator(Motion.EASE_OUT);
        }
    }

    /** Arriba, las filas de abajo solo asoman (40 %); al bajar a la grilla vuelven a verse completas. */
    private void dimLowerRows(float alpha, boolean animate) {
        for (int i = 1; i < grid.getChildCount(); i++) {
            View child = grid.getChildAt(i);
            float target = i == 1 ? 1f : alpha;
            child.animate().cancel();
            if (animate && Motion.enabled()) {
                child.animate().alpha(target).setDuration(320).setInterpolator(Motion.EASE_OUT);
            } else {
                child.setAlpha(target);
            }
        }
    }

    /** Un control de música recibió el foco: la pantalla sube a la parte de arriba para que se vea. */
    private void focusTopShelf() {
        setExpanded(false);
        ((GridScroller) scroll).align(0, fastNavigation);
    }

    private void restoreFocus(boolean top) {
        View target = top ? first : cards.get(selectedCard);
        if (target == null) target = first;
        if (target != null) target.requestFocus();
    }

    private void moveToGrid() {
        if (focusRows.size() > 1) focusRows.get(1).get(0).requestFocus();
        else showSearch();
    }

    private void updateClock() {
        if (clock == null) return;
        String value = DateFormat.getTimeFormat(this).format(new Date());
        if (value.contentEquals(clock.getText())) return;
        clock.setText(value);
        Motion.enter(clock, 250, 1, 0, 0, Motion.EASE_IN_OUT);
    }

    private void updateBlur() {
        blurred.animate().cancel();
        blurred.animate().alpha(gridExpanded || overlay.open() ? 1 : 0)
            .setDuration(Motion.duration(420)).setInterpolator(Motion.EASE_OUT);
        // El crédito de la foto acompaña al paisaje nítido: con un panel abierto se veía suelto sobre el difuminado.
        if (credit != null) {
            credit.animate().cancel();
            credit.animate().alpha(gridExpanded || overlay.open() ? 0f : 1f).setDuration(Motion.duration(240));
        }
        showMusicBackdrop();
    }

    private void showMusicBackdrop() {
        musicBackdrop.animate().cancel();
        musicBackdrop.animate().alpha(!gridExpanded && !overlay.open() && lastArtwork != null
            && Media.playing(media.selected()) ? 1 : 0).setDuration(Motion.duration(350))
            .setInterpolator(Motion.EASE_IN_OUT);
    }

    private void homePressed() {
        long now = SystemClock.uptimeMillis();
        if (draftOrder != null) finishMove(false);
        if (switcherOpen) { overlay.closeAll(); lastHome = 0; return; }
        if (now - lastHome <= 400) {
            lastHome = 0;
            overlay.closeAll();
            showSwitcher();
        } else {
            lastHome = now;
            if (overlay.open()) overlay.closeAll();
            if (gridExpanded) restoreFocus(true);
        }
    }

    @Override public void onBackPressed() {
        if (welcomeSteps != null && overlay.top() == welcomeSteps.getParent()) dismissWelcome();
        if (draftOrder != null) finishMove(false);
        else if (overlay.open()) overlay.pop();
        else if (gridExpanded) restoreFocus(true);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        fastNavigation = event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() > 0;
        pointerFocus = false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            if (scanning != null && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                    || event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                endScan();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        int key = event.getKeyCode();
        if (draftOrder != null && handleMove(key)) return true;
        // Menú, o Info (el botón de información de Apple TV Remote a través del puente), abren el Centro de control.
        if (key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_INFO) { showControl(); return true; }
        if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN || key == KeyEvent.KEYCODE_VOLUME_MUTE) {
            home.postDelayed(() -> { if (volumeSlider != null) volumeSlider.refresh(); }, 150);
        }
        if (key == KeyEvent.KEYCODE_APP_SWITCH) { showSwitcher(); return true; }
        if (key == KeyEvent.KEYCODE_SEARCH) {
            if (!searchOpen) { overlay.closeAll(); showSearch(); }
            return true;
        }
        if (key == KeyEvent.KEYCODE_HOME) { homePressed(); return true; }
        if (media.command(key)) {
            MediaMetadata metadata = media.selected().getMetadata();
            if (metadata != null) notifyUser(metadata.getDescription().getTitle());
            return true;
        }
        View focused = getCurrentFocus();
        // El reloj está fuera del ScrollView, y ScrollView se come las flechas que no encuentran destino dentro.
        if (key == KeyEvent.KEYCODE_DPAD_UP && focused != null && controlEntry != null && !overlay.open()
                && focused != controlEntry && focused.getNextFocusUpId() == controlEntry.getId()) {
            controlEntry.requestFocus();
            return true;
        }
        // Arriba y abajo entre filas: a la tarjeta más cercana en pantalla (las filas de contenido se desplazan).
        if ((key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) && focused != null
                && !overlay.open() && draftOrder == null) {
            int row = rowOf(focused);
            int target = row + (key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1);
            if (row >= 0 && target >= 0 && target < focusRows.size()) {
                nearest(focusRows.get(target), focused).requestFocus();
                return true;
            }
        }
        if (focused != null && event.getRepeatCount() == 0 && !overlay.open()) {
            int neighbor = key == KeyEvent.KEYCODE_DPAD_LEFT ? focused.getNextFocusLeftId()
                : key == KeyEvent.KEYCODE_DPAD_RIGHT ? focused.getNextFocusRightId()
                : key == KeyEvent.KEYCODE_DPAD_DOWN ? focused.getNextFocusDownId() : 0;
            // Derecha desde la última tarjeta de arriba abre el Centro de control (está a la derecha).
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && neighbor == focused.getId()
                    && !focusRows.isEmpty() && focusRows.get(0).contains(focused)) {
                showControl();
                return true;
            }
            if (neighbor > 0 && neighbor == focused.getId() && Motion.enabled()) {
                focused.animate().cancel();
                float x = key == KeyEvent.KEYCODE_DPAD_DOWN ? 0 : dp(8) * (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                float y = key == KeyEvent.KEYCODE_DPAD_DOWN ? dp(8) : 0;
                focused.animate().translationX(x).translationY(y).setDuration(90).setInterpolator(Motion.EASE_OUT)
                    .withEndAction(() -> focused.animate().translationX(0).translationY(0)
                        .setDuration(130).setInterpolator(Motion.SPRING));
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (scanning != null && (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL)) endScan();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchTracking = !overlay.open();
                startX = event.getX(); startY = event.getY();
                touchStart = SystemClock.uptimeMillis();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL: touchTracking = false; break;
            case MotionEvent.ACTION_UP:
                if (touchTracking && !overlay.open()) {
                    touchTracking = false;
                    float dx = event.getX() - startX, dy = event.getY() - startY;
                    int side = edge(startX);
                    boolean panel = dx * -side > dp(68) && Math.abs(dx) > Math.abs(dy);
                    boolean gridGesture = Math.abs(dy) > dp(65) && Math.abs(dy) > Math.abs(dx) * 1.3f;
                    if (panel || gridGesture) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        if (panel) showControl();
                        else if (dy < 0 && startY > home.getHeight() - dp(42)
                                && SystemClock.uptimeMillis() - touchStart >= 250) showSwitcher();
                        else moveToGrid();
                        return true;
                    }
                }
                break;
            default: break;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (!overlay.open() && event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_SCROLL) {
                float vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (vertical > 0 && edge(event.getX()) != 0) { showControl(); return true; }
                // La rueda avanza de a una fila completa, como el D-pad: arriba del todo vuelve la música.
                long now = SystemClock.uptimeMillis();
                if (vertical != 0 && now - lastWheel > 140) {
                    lastWheel = now;
                    wheelStep(vertical < 0 ? 1 : -1);
                }
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private void wheelStep(int direction) {
        if (focusRows.isEmpty()) return;
        View focused = getCurrentFocus();
        int row = -1, column = 0;
        for (int y = 0; y < focusRows.size(); y++) {
            int x = focusRows.get(y).indexOf(focused);
            if (x >= 0) { row = y; column = x; break; }
        }
        pointerFocus = false;
        if (row < 0) {
            // Desde la música o el reloj: bajar entra a la fila de arriba; subir no hace nada.
            if (direction > 0) restoreFocus(true);
            return;
        }
        int target = Math.max(0, Math.min(focusRows.size() - 1, row + direction));
        if (target == row) {
            if (direction < 0 && heroMedia.getVisibility() == View.VISIBLE) heroPlayer.playPause.requestFocus();
            return;
        }
        at(focusRows.get(target), column).requestFocus();
    }

    private void handleAction(Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Dock.ACTION_SWITCHER.equals(action)) home.post(() -> { overlay.closeAll(); showSwitcher(); });
        else if (Dock.ACTION_CONTROL.equals(action)) home.post(() -> { overlay.closeAll(); showControl(); });
        else if (Dock.ACTION_WELCOME.equals(action)) {
            // "reiniciar": la guía vuelve a su estado de primer arranque (solo sus preferencias, nada más).
            if (intent.getBooleanExtra("reiniciar", false)) {
                Setup.prefs(this).edit().clear().commit();
                welcomeOffered = false;
                home.post(() -> { overlay.closeAll(); home.postDelayed(offerWelcome, 600); });
            } else {
                home.post(() -> { overlay.closeAll(); showWelcome(); });
            }
        }
    }

    private boolean dockEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String component = new android.content.ComponentName(this, Dock.class).flattenToString();
        return enabled != null && enabled.contains(component);
    }

    private void trackEdgeHover(MotionEvent event) {
        int next = event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT ? 0 : edge(event.getX());
        if (next == hoverEdge) return;
        hoverEdge = next;
        home.removeCallbacks(edgeAction);
        if (next != 0) home.postDelayed(edgeAction, 350);
    }

    private int edge(float x) { return x <= dp(20) ? -1 : x >= home.getWidth() - dp(20) ? 1 : 0; }

    private void showControl() {
        if (overlay.open()) return;
        home.removeCallbacks(edgeAction);
        hoverEdge = 0;
        LinearLayout content = overlay.panel(420, true, () -> {
            controlMedia = null;
            controlPlayer = null;
            brightnessSlider = null;
            volumeSlider = null;
        });
        content.setPadding(dp(22), dp(20), dp(22), dp(18));

        // Encabezado en una línea: hora, fecha y botón de información del sistema.
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView time = text(DateFormat.getTimeFormat(this).format(new Date()), 26, Theme.TEXT_PRIMARY, true);
        header.addView(time);
        TextView date = text(capitalized(new java.text.SimpleDateFormat("EEEE d MMM", new java.util.Locale("es", "CL")).format(new Date())),
            15, Theme.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(0, -2, 1);
        dateParams.setMarginStart(dp(12));
        header.addView(date, dateParams);
        Profiles.Avatar avatar = new Profiles.Avatar(this);
        avatar.bind(profiles.name(profiles.current()), profiles.color(profiles.current()));
        View person = roundButton(avatar, 30, "Perfil: " + profiles.name(profiles.current()),
            () -> { overlay.closeAll(); showProfiles(); });
        header.addView(person, new LinearLayout.LayoutParams(dp(40), dp(40)));
        View info = roundButton("info", "Sistema", () -> { overlay.closeAll(); showSystem(); });
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(dp(40), dp(40));
        infoParams.setMarginStart(dp(8));
        header.addView(info, infoParams);
        content.addView(header);

        // Brillo y volumen lado a lado.
        LinearLayout levels = new LinearLayout(this);
        levels.setClipChildren(false);
        brightnessSlider = new Slider(this, "brightness", null, "Brillo", 100, 10,
            this::readBrightness, this::writeBrightness);
        brightnessSlider.setCompact();
        android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
        int stream = android.media.AudioManager.STREAM_MUSIC;
        volumeSlider = new Slider(this, "volume", "volume-off", "Volumen", audio.getStreamMaxVolume(stream), 1,
            () -> audio.getStreamVolume(stream), level -> {
                try { audio.setStreamVolume(stream, level, 0); }
                catch (SecurityException blocked) { notifyUser("No se puede cambiar el volumen ahora."); }
            });
        volumeSlider.setCompact();
        levels.addView(brightnessSlider, new LinearLayout.LayoutParams(0, dp(50), 1));
        LinearLayout.LayoutParams volumeParams = new LinearLayout.LayoutParams(0, dp(50), 1);
        volumeParams.setMarginStart(dp(10));
        levels.addView(volumeSlider, volumeParams);
        addSpaced(content, levels, 16);

        if (!dockEnabled()) {
            addSpaced(content, button("Activar la barra para el mouse", () -> {
                overlay.closeAll();
                notifyUser("Abre «Barra de Butake para el mouse» y actívala");
                open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }), 10);
        }

        // Reproduciendo, en una tarjeta compacta (solo si hay algo).
        controlMedia = column();
        controlMedia.setPadding(dp(14), dp(12), dp(14), dp(12));
        controlMedia.setBackground(Theme.round(this, 0x14ffffff, 20));
        addSpaced(content, controlMedia, 12);
        refreshControlMedia();
        controlMedia.setVisibility(controlMedia.getChildCount() == 0 ? View.GONE : View.VISIBLE);

        // Accesos en cuadrícula de 3 columnas.
        String[] labels = {"Apps abiertas", "Fondo", "Mandos", "Wi-Fi", "Bluetooth", "Ajustes"};
        String[] glyphs = {"switch", "photo", "remote", "wifi", "bluetooth", "gear"};
        Runnable[] actions = {this::showSwitcher, this::showBackgrounds, this::openRemote,
            () -> open(new Intent(Settings.ACTION_WIFI_SETTINGS)), () -> open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)),
            () -> open(new Intent(Settings.ACTION_SETTINGS))};
        for (int i = 0; i < actions.length; i++) {
            Runnable action = actions[i];
            actions[i] = () -> {
                overlay.closeAll();
                action.run();
            };
        }
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setClipChildren(false);
            for (int c = 0; c < 3; c++) {
                int i = r * 3 + c;
                View tile = quickButton(labels[i], glyphs[i], actions[i]);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(74), 1);
                if (c > 0) params.setMarginStart(dp(10));
                row.addView(tile, params);
                if (c == 2) tile.setOnKeyListener((v, key, event) -> {
                    if (key != KeyEvent.KEYCODE_DPAD_RIGHT || event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    overlay.pop();
                    return true;
                });
            }
            addSpaced(content, row, r == 0 ? 12 : 10);
        }
        if (updater != null && !updater.prepared().isEmpty()) {
            // Actualización lista: un botón claro, sin entrar a Ajustes.
            addSpaced(content, button("Instalar actualización " + updater.prepared() + " y reiniciar",
                this::restartForUpdate), 12);
        }
        addSpaced(content, text("Inicio dos veces: cambiar de app  ·  Mantén OK: editar Inicio",
            12, Theme.TEXT_TERTIARY, false), 14);
        brightnessSlider.requestFocus();
    }

    /** Botón redondo pequeño con ícono (encabezado del Centro de control). */
    private View roundButton(String symbol, String label, Runnable action) {
        return roundButton(new Glyph(this, symbol), 22, label, action);
    }

    private View roundButton(View glyph, int size, String label, Runnable action) {
        LinearLayout button = new LinearLayout(this);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setClickable(true);
        button.setDefaultFocusHighlightEnabled(false);
        button.setContentDescription(label);
        button.addView(glyph, new LinearLayout.LayoutParams(dp(size), dp(size)));
        button.setBackground(Theme.round(this, 0x1fffffff, Theme.PILL));
        button.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        button.setOnFocusChangeListener((view, focused) -> {
            button.setBackground(Theme.round(this, focused ? Theme.GLASS_FILL_FOCUSED : 0x1fffffff, Theme.PILL));
            glyph.invalidate();
            button.animate().scaleX(focused ? 1.12f : 1).scaleY(focused ? 1.12f : 1)
                .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING);
        });
        button.setOnClickListener(view -> { Motion.press(button, 1.12f); action.run(); });
        return button;
    }

    /** Brillo de la pantalla del HP en porcentaje. Nunca baja de un mínimo visible para no dejarla negra. */
    private int readBrightness() {
        int raw = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        return Math.round((Math.max(MIN_BRIGHTNESS, raw) - MIN_BRIGHTNESS) * 100f / (255 - MIN_BRIGHTNESS));
    }

    private void writeBrightness(int percent) {
        if (!Settings.System.canWrite(this)) {
            notifyUser("Permite a Butake cambiar ajustes del sistema para controlar el brillo");
            open(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
            return;
        }
        int raw = MIN_BRIGHTNESS + Math.round(percent * (255 - MIN_BRIGHTNESS) / 100f);
        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, raw);
    }

    private View quickButton(String label, String symbol, Runnable action) {
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER);
        card.setContentDescription(label);
        card.setClickable(true);
        card.setFocusable(true);
        card.setDefaultFocusHighlightEnabled(false);
        card.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        card.setOnClickListener(view -> action.run());
        Glyph icon = new Glyph(this, symbol);
        TextView title = text(label, 14, Theme.TEXT_PRIMARY, true);
        title.setGravity(Gravity.CENTER);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));
        addSpaced(card, title, 6);
        card.setBackground(Theme.round(this, 0x17ffffff, 18));
        card.setOnFocusChangeListener((view, focused) -> {
            card.setBackground(Theme.round(this, focused ? Theme.GLASS_FILL_FOCUSED : 0x17ffffff, 18));
            title.setTextColor(focused ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
            icon.invalidate();
            card.animate().cancel();
            card.animate().scaleX(focused ? 1.03f : 1).scaleY(focused ? 1.03f : 1)
                .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING).withLayer();
        });
        return card;
    }

    /** Buscar en apps y en los títulos de las filas de contenido; al final, YouTube y Google Play. */
    private void showSearch() {
        if (searchOpen) return;
        searchOpen = true;
        LinearLayout content = overlay.panel(720, false, () -> searchOpen = false);
        anchorTop(content);
        heading(content, "Buscar");
        EditText query = field("Apps, películas, series y más");
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        addSpaced(content, query, 14);
        LinearLayout results = column();
        whenKeyboardCloses(query, () -> firstFocusable(results));
        results.setClipChildren(false);
        results.setClipToPadding(false);
        addSpaced(content, results, 4);
        Runnable filter = () -> {
            results.removeAllViews();
            String typed = query.getText().toString().trim();
            String needle = plain(typed);
            if (needle.isEmpty()) {
                // Sin texto: búsquedas recientes y atajos, para no empezar desde cero con el mando.
                List<String> recent = preferenceList("recent_searches");
                if (!recent.isEmpty()) {
                    addSpaced(results, sectionTitle("Búsquedas recientes"), 16);
                    for (String past : recent) {
                        addSpaced(results, resultRow(null, "search", past, "", () -> {
                            query.setText(past);
                            query.setSelection(past.length());
                            firstFocusable(results);
                        }), 8);
                    }
                }
                addSpaced(results, sectionTitle("Atajos"), 16);
                for (Shortcut shortcut : shortcuts().subList(0, 4)) {
                    addSpaced(results, resultRow(null, shortcut.symbol, shortcut.title, shortcut.detail,
                        () -> { overlay.closeAll(); shortcut.action.run(); }), 8);
                }
                addSpaced(results, text("Busca apps, ajustes, lo que estás viendo, o directo en YouTube y Google Play.",
                    Theme.LABEL, Theme.TEXT_SECONDARY, false), 14);
                return;
            }
            // Apps: primero las que empiezan con lo escrito (o una de sus palabras), después las que lo contienen.
            List<Apps.Entry> matches = new ArrayList<>();
            for (Apps.Entry entry : apps) {
                if (HIDDEN_APPS.contains(entry.pkg)) continue;
                if (plain(entry.title).contains(needle)) matches.add(entry);
            }
            matches.sort(java.util.Comparator.comparingInt(entry -> startsWord(plain(entry.title), needle) ? 0 : 1));
            int found = 0;
            for (Apps.Entry entry : matches) {
                if (found >= 5) break;
                if (found == 0) addSpaced(results, sectionTitle("Apps"), 16);
                addSpaced(results, resultRow(entry.icon, null, entry.title, entry.television ? "" : "App de teléfono",
                    () -> { remember(typed); overlay.closeAll(); launch(entry, null); }), 8);
                found++;
            }
            int settingsFound = 0;
            for (Shortcut shortcut : shortcuts()) {
                if (settingsFound >= 4 || !shortcut.matches(needle)) continue;
                if (settingsFound == 0) addSpaced(results, sectionTitle("Ajustes y Butake"), 16);
                addSpaced(results, resultRow(null, shortcut.symbol, shortcut.title, shortcut.detail,
                    () -> { remember(typed); overlay.closeAll(); shortcut.action.run(); }), 8);
                settingsFound++;
            }
            int programs = 0;
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Channels.Row row : contentRows) {
                for (Channels.Program program : row.items) {
                    if (programs >= 5) break;
                    if (!plain(program.title).contains(needle)) continue;
                    if (!seen.add(program.pkg + "|" + program.title)) continue;
                    if (programs == 0) addSpaced(results, sectionTitle("Para ver"), 16);
                    Apps.Entry source = findApp(program.pkg);
                    addSpaced(results, resultRow(source == null ? null : source.icon, "video", program.title,
                        program.source, () -> { remember(typed); overlay.closeAll(); openProgram(program, null); }), 8);
                    programs++;
                }
            }
            if (found + settingsFound + programs == 0) {
                addSpaced(results, text("Nada con «" + typed + "» en este equipo. Búscalo en:",
                    Theme.BODY, Theme.TEXT_SECONDARY, false), 14);
            } else {
                addSpaced(results, sectionTitle("Buscar en otras apps"), 16);
            }
            Intent youtube = youtubeSearch(typed);
            if (youtube != null) {
                addSpaced(results, resultRow(null, "video", "Buscar «" + typed + "» en YouTube", "",
                    () -> { remember(typed); overlay.closeAll(); open(youtube); }), 8);
            }
            addSpaced(results, resultRow(null, "play-store", "Buscar «" + typed + "» en Google Play", "Apps y juegos",
                () -> { remember(typed); overlay.closeAll(); openPlayStoreSearch(typed); }), 8);
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
        // "Buscar" en el teclado: baja al primer resultado para elegir con el mando.
        query.setOnEditorActionListener((view, action, event) -> {
            View next = view.focusSearch(View.FOCUS_DOWN);
            if (next != null) next.requestFocus();
            return true;
        });
        filter.run();
        query.requestFocus();
    }

    private static String capitalized(String value) {
        return value.isEmpty() ? value : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    /** Texto para comparar: minúsculas y sin tildes (buscar "musica" encuentra "Música"). */
    private static String plain(String value) {
        String lower = value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
        return java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }

    private static boolean startsWord(String haystack, String needle) {
        if (haystack.startsWith(needle)) return true;
        for (String word : haystack.split("[^\\p{L}\\p{N}]+")) if (word.startsWith(needle)) return true;
        return false;
    }

    /** Guarda la búsqueda (las 5 últimas, sin repetir) para ofrecerla al volver a abrir Buscar. */
    private void remember(String typed) {
        if (typed.isEmpty()) return;
        List<String> recent = new ArrayList<>(preferenceList("recent_searches"));
        recent.removeIf(past -> plain(past).equals(plain(typed)));
        recent.add(0, typed);
        while (recent.size() > 5) recent.remove(recent.size() - 1);
        savePreferenceList("recent_searches", recent);
    }

    /** Ajustes y funciones de Butake que se pueden encontrar escribiendo (con palabras clave en español). */
    private static final class Shortcut {
        final String symbol, title, detail, keywords;
        final Runnable action;
        Shortcut(String symbol, String title, String detail, String keywords, Runnable action) {
            this.symbol = symbol; this.title = title; this.detail = detail; this.keywords = plain(title + " " + keywords);
            this.action = action;
        }
        boolean matches(String needle) {
            for (String word : keywords.split(" ")) if (word.startsWith(needle)) return true;
            return keywords.contains(needle) && needle.length() >= 3;
        }
    }

    private List<Shortcut> shortcuts() {
        List<Shortcut> list = new ArrayList<>();
        list.add(new Shortcut("wifi", "Wi-Fi", "Ajustes", "wifi internet red inalambrica conexion",
            () -> open(new Intent(Settings.ACTION_WIFI_SETTINGS))));
        list.add(new Shortcut("bluetooth", "Bluetooth", "Ajustes", "audifonos parlante control joystick emparejar",
            () -> open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))));
        list.add(new Shortcut("remote", "Mandos", "Butake", "control remoto celular iphone android mando",
            this::openRemote));
        list.add(new Shortcut("photo", "Fondo de pantalla", "Butake", "fondo imagen foto paisaje",
            this::showBackgrounds));
        list.add(new Shortcut("system", "Pantalla", "Ajustes", "pantalla resolucion tamano hdmi tv brillo",
            () -> open(new Intent(Settings.ACTION_DISPLAY_SETTINGS))));
        list.add(new Shortcut("volume", "Sonido", "Ajustes", "sonido audio volumen parlantes",
            () -> open(new Intent(Settings.ACTION_SOUND_SETTINGS))));
        list.add(new Shortcut("person", "Cuentas", "Ajustes", "cuenta google correo usuario sesion",
            () -> open(new Intent(Settings.ACTION_SYNC_SETTINGS))));
        list.add(new Shortcut("check", "Prepara tu Butake OS", "Guía", "guia registro gsf google play certificado",
            this::showWelcome));
        list.add(new Shortcut("switch", "Apps abiertas", "Butake", "abiertas recientes cambiar cerrar multitarea",
            this::showSwitcher));
        list.add(new Shortcut("info", "Sistema", "Butake", "sistema version informacion equipo acerca",
            this::showSystem));
        list.add(new Shortcut("gear", "Fecha y hora", "Ajustes", "fecha hora reloj zona",
            () -> open(new Intent(Settings.ACTION_DATE_SETTINGS))));
        list.add(new Shortcut("gear", "Idioma y teclado", "Ajustes", "idioma teclado lenguaje espanol",
            () -> open(new Intent(Settings.ACTION_LOCALE_SETTINGS))));
        list.add(new Shortcut("gear", "Aplicaciones", "Ajustes", "apps aplicaciones desinstalar permisos almacenamiento",
            () -> open(new Intent(Settings.ACTION_APPLICATION_SETTINGS))));
        return list;
    }

    private void openPlayStoreSearch(String typed) {
        if (Setup.account(this) != Setup.State.DONE) { openPlayStore(); return; }
        open(playSearch(typed));
    }

    /** Panel fijo arriba: al crecer con resultados no salta de posición. */
    private void anchorTop(LinearLayout content) {
        View panel = (View) content.getParent();
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.topMargin = dp(Theme.SAFE_Y + 20);
        panel.setLayoutParams(params);
    }

    /** YouTube para TV y, si no está, YouTube de teléfono. Null si no hay ninguno. */
    private Intent youtubeSearch(String typed) {
        android.content.pm.PackageManager pm = getPackageManager();
        for (String pkg : new String[]{"com.google.android.youtube.tv", "com.google.android.youtube"}) {
            Intent search = new Intent(Intent.ACTION_SEARCH).setPackage(pkg)
                .putExtra(android.app.SearchManager.QUERY, typed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pm.resolveActivity(search, 0) != null) return search;
            Intent view = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(typed)))
                .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pm.resolveActivity(view, 0) != null) return view;
        }
        return null;
    }

    private Intent playSearch(String typed) {
        Intent search = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(typed) + "&c=apps"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent store = new Intent(search).setPackage(PLAY_STORE);
        return getPackageManager().resolveActivity(store, 0) != null ? store : search;
    }

    /** Resultado de búsqueda: ícono, título y detalle a la derecha. Vidrio que se vuelve blanco al enfocarse. */
    private View resultRow(android.graphics.drawable.Drawable icon, String symbol, String title, String detail, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(14), dp(8), dp(16), dp(8));
        row.setFocusable(true);
        row.setClickable(true);
        row.setDefaultFocusHighlightEnabled(false);
        row.setContentDescription(detail.isEmpty() ? title : title + ", " + detail);
        View image;
        if (icon != null) {
            ImageView picture = new ImageView(this);
            picture.setImageDrawable(icon);
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image = picture;
        } else {
            image = new Glyph(this, symbol == null ? "search" : symbol);
        }
        row.addView(image, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView name = text(title, Theme.ROW, Theme.TEXT_PRIMARY, true);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1);
        nameParams.setMarginStart(dp(14));
        row.addView(name, nameParams);
        TextView extra = text(detail, Theme.LABEL, Theme.TEXT_SECONDARY, false);
        extra.setSingleLine();
        extra.setEllipsize(android.text.TextUtils.TruncateAt.END);
        extra.setMaxWidth(dp(220));
        LinearLayout.LayoutParams extraParams = new LinearLayout.LayoutParams(-2, -2);
        extraParams.setMarginStart(dp(12));
        if (!detail.isEmpty()) row.addView(extra, extraParams);
        row.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        row.setOnClickListener(view -> { Motion.press(row, 1.02f); action.run(); });
        row.setBackground(Theme.round(this, Theme.GLASS_FILL, Theme.CARD));
        row.setOnFocusChangeListener((view, focused) -> {
            row.setBackground(Theme.round(this, focused ? Theme.GLASS_FILL_FOCUSED : Theme.GLASS_FILL, Theme.CARD));
            name.setTextColor(focused ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
            extra.setTextColor(focused ? 0xb3111111 : Theme.TEXT_SECONDARY);
            image.invalidate();
            row.animate().cancel();
            row.animate().scaleX(focused ? 1.02f : 1).scaleY(focused ? 1.02f : 1)
                .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING).withLayer();
        });
        return row;
    }

    /** Campo de texto de vidrio con borde claro al enfocarse. */
    private EditText field(String hint) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setTextSize(Theme.ROW);
        field.setTextColor(Theme.TEXT_PRIMARY);
        field.setHintTextColor(Theme.TEXT_TERTIARY);
        field.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        field.setPadding(dp(18), dp(12), dp(18), dp(12));
        field.setDefaultFocusHighlightEnabled(false);
        field.setSelectAllOnFocus(false);
        Runnable style = () -> {
            GradientDrawable shape = Theme.round(this, field.hasFocus() ? 0x40ffffff : Theme.GLASS_FILL, Theme.CARD);
            if (field.hasFocus()) shape.setStroke(dp(2), 0xccffffff);
            field.setBackground(shape);
        };
        field.setOnFocusChangeListener((view, focused) -> style.run());
        style.run();
        return field;
    }

    /** Selector de perfiles: una ficha por persona y "Nuevo perfil". Mantener OK sobre una ficha la edita. */
    private void showProfiles() { showProfiles(false); }

    /**
     * ¿Quién está viendo? Fichas centradas; "Editar perfiles" cambia el panel a modo edición (OK sobre un perfil abre
     * nombre, color y borrar), porque mantener OK no es evidente con el mando.
     */
    private void showProfiles(boolean editing) {
        LinearLayout panel = overlay.panel(760, false, null);
        heading(panel, editing ? "Editar perfiles" : "¿Quién está viendo?");
        addSpaced(panel, text(editing ? "Elige el perfil que quieres cambiar: nombre, color o borrarlo."
            : "Cada perfil tiene sus favoritos, su orden de apps y su fondo.",
            Theme.BODY, Theme.TEXT_SECONDARY, false), 6);
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setOverScrollMode(View.OVER_SCROLL_NEVER);
        strip.setClipChildren(false);
        strip.setClipToPadding(false);
        strip.setFillViewport(true);
        LinearLayout tiles = new LinearLayout(this);
        tiles.setGravity(Gravity.CENTER_HORIZONTAL);
        tiles.setClipChildren(false);
        tiles.setClipToPadding(false);
        tiles.setPadding(dp(6), dp(18), dp(6), dp(10));
        strip.addView(tiles, new FrameLayout.LayoutParams(-1, -2));
        addSpaced(panel, strip, 12);
        String current = profiles.current();
        View selected = null;
        for (String id : profiles.ids()) {
            Runnable edit = () -> showProfileEdit(id);
            View tile = profileTile(profiles.name(id), profiles.color(id), editing ? "edit" : null, id.equals(current),
                editing ? edit : () -> switchProfile(id), edit);
            addTile(tiles, tile);
            if (id.equals(current)) selected = tile;
        }
        if (!editing && profiles.ids().size() < 8) {
            addTile(tiles, profileTile("Nuevo perfil", 0x26ffffff, "add", false, () -> showProfileName(null), null));
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView toggle = button(editing ? "Listo" : "Editar perfiles", () -> { overlay.pop(); showProfiles(!editing); });
        toggle.setGravity(Gravity.CENTER);
        toggle.setMinWidth(dp(200));
        actions.addView(toggle);
        addSpaced(panel, actions, 14);
        if (selected != null) selected.requestFocus();
    }

    private void addTile(LinearLayout tiles, View tile) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(118), -2);
        if (tiles.getChildCount() > 0) params.setMarginStart(dp(14));
        tiles.addView(tile, params);
    }

    private View profileTile(String name, int color, String symbol, boolean current, Runnable action, Runnable edit) {
        LinearLayout tile = column();
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setClipChildren(false);
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setDefaultFocusHighlightEnabled(false);
        tile.setContentDescription(current ? name + ", en uso" : name);
        FrameLayout face = new FrameLayout(this) {
            // El anillo y el glifo se dibujan como enfocados cuando la ficha lo está.
            @Override public boolean isFocused() { return tile.isFocused(); }
        };
        boolean editBadge = "edit".equals(symbol);
        String glyph = editBadge ? null : symbol;
        if (glyph == null) {
            Profiles.Avatar avatar = new Profiles.Avatar(this);
            avatar.bind(name, color);
            face.addView(avatar, new FrameLayout.LayoutParams(-1, -1));
            if (editBadge) {
                FrameLayout badge = new FrameLayout(this) {
                    @Override public boolean isFocused() { return true; }
                };
                badge.setBackground(Theme.round(this, Theme.GLASS_FILL_FOCUSED, Theme.PILL));
                badge.setElevation(dp(4));
                badge.addView(new Glyph(this, "gear"), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
                face.addView(badge, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.BOTTOM | Gravity.END));
            } else if (current) {
                // Perfil en uso: marca blanca con check (el anillo queda solo para el foco).
                FrameLayout badge = new FrameLayout(this) {
                    @Override public boolean isFocused() { return true; }
                };
                badge.setBackground(Theme.round(this, Theme.GLASS_FILL_FOCUSED, Theme.PILL));
                badge.setElevation(dp(4));
                badge.addView(new Glyph(this, "check"), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
                face.addView(badge, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.BOTTOM | Gravity.END));
            }
        } else {
            face.setBackground(Theme.round(this, color, Theme.PILL));
            face.addView(new Glyph(this, glyph), new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        }
        tile.addView(face, new LinearLayout.LayoutParams(dp(84), dp(84)));
        TextView label = text(name, Theme.LABEL, current ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY, true);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine();
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
        labelParams.topMargin = dp(12);
        tile.addView(label, labelParams);
        tile.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        tile.setOnClickListener(view -> { Motion.press(face, 1.1f); action.run(); });
        if (edit != null) {
            tile.setOnLongClickListener(view -> { edit.run(); return true; });
            tile.setOnContextClickListener(view -> { edit.run(); return true; });
        }
        tile.setOnFocusChangeListener((view, focused) -> {
            label.setTextColor(focused || current ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY);
            if (glyph != null) face.setBackground(Theme.round(this, focused ? Theme.GLASS_FILL_FOCUSED : color, Theme.PILL));
            invalidateTree(face);
            face.animate().cancel();
            face.animate().scaleX(focused ? 1.1f : 1).scaleY(focused ? 1.1f : 1)
                .translationZ(focused ? dp(16) : 0)
                .setDuration(Motion.duration(focused ? 260 : 180))
                .setInterpolator(focused ? Motion.SPRING : Motion.EASE_OUT);
        });
        return tile;
    }

    private static void invalidateTree(View view) {
        view.invalidate();
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) invalidateTree(group.getChildAt(i));
        }
    }

    private void switchProfile(String id) {
        boolean same = id.equals(profiles.current());
        overlay.closeAll();
        if (same) return;
        profiles.select(id);
        backgroundFile = Profiles.backgroundFile(getFilesDir(), id);
        worker.execute(() -> migrateGallery(id));
        selectedCard = null;
        bindProfileEntry();
        applyBackground(appearance.getString(profiles.key("background"), ORIGINAL));
        renderGrid();
        restoreFocus(true);
        notifyUser("Perfil de " + profiles.name(id));
    }

    /** Editar un perfil: nombre, color y borrar ("Principal" no se borra). */
    private void showProfileEdit(String id) {
        LinearLayout panel = overlay.panel(560, false, null);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Profiles.Avatar avatar = new Profiles.Avatar(this);
        avatar.bind(profiles.name(id), profiles.color(id));
        header.addView(avatar, new LinearLayout.LayoutParams(dp(52), dp(52)));
        TextView title = text(profiles.name(id), Theme.TITLE, Theme.TEXT_PRIMARY, true);
        title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.setMarginStart(dp(16));
        header.addView(title, titleParams);
        panel.addView(header);
        TextView rename = button("Cambiar nombre", () -> showProfileName(id));
        addSpaced(panel, rename, 18);
        addSpaced(panel, text("Color", Theme.LABEL, Theme.TEXT_SECONDARY, true), 16);
        LinearLayout swatches = new LinearLayout(this);
        swatches.setClipChildren(false);
        swatches.setClipToPadding(false);
        swatches.setPadding(dp(4), dp(8), dp(4), dp(4));
        List<Profiles.Avatar> marks = new ArrayList<>();
        for (int color : Profiles.COLORS) {
            FrameLayout swatch = new FrameLayout(this);
            swatch.setFocusable(true);
            swatch.setClickable(true);
            swatch.setDefaultFocusHighlightEnabled(false);
            swatch.setContentDescription("Color");
            Profiles.Avatar dot = new Profiles.Avatar(this);
            dot.bind(profiles.name(id), color);
            dot.setRing(color == profiles.color(id));
            marks.add(dot);
            swatch.addView(dot, new FrameLayout.LayoutParams(-1, -1));
            swatch.setOnFocusChangeListener((view, focused) -> {
                dot.invalidate();
                swatch.animate().scaleX(focused ? 1.15f : 1).scaleY(focused ? 1.15f : 1)
                    .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING);
            });
            swatch.setOnClickListener(view -> {
                profiles.setColor(id, color);
                for (int i = 0; i < marks.size(); i++) marks.get(i).setRing(Profiles.COLORS[i] == color);
                avatar.bind(profiles.name(id), color);
                bindProfileEntry();
                Motion.press(swatch, 1.15f);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(40), dp(40));
            if (swatches.getChildCount() > 0) params.setMarginStart(dp(14));
            swatches.addView(swatch, params);
        }
        addSpaced(panel, swatches, 4);
        if (!Profiles.MAIN.equals(id)) {
            addSpaced(panel, button("Borrar perfil", () -> confirmDeleteProfile(id)), 18);
        }
        rename.requestFocus();
    }

    private void confirmDeleteProfile(String id) {
        LinearLayout panel = overlay.panel(520, false, null);
        heading(panel, "¿Borrar «" + profiles.name(id) + "»?");
        addSpaced(panel, text("Se borran sus favoritos, su orden de apps y su fondo. Las apps no se desinstalan.",
            Theme.BODY, Theme.TEXT_SECONDARY, false), 8);
        TextView cancel = button("Cancelar", overlay::pop);
        addSpaced(panel, cancel, 18);
        addSpaced(panel, button("Borrar", () -> {
            boolean current = id.equals(profiles.current());
            String name = profiles.name(id);
            profiles.delete(id, getFilesDir());
            overlay.closeAll();
            if (current) {
                backgroundFile = Profiles.backgroundFile(getFilesDir(), profiles.current());
                selectedCard = null;
                applyBackground(appearance.getString(profiles.key("background"), ORIGINAL));
                renderGrid();
                restoreFocus(true);
            }
            bindProfileEntry();
            notifyUser("Se borró el perfil " + name);
        }), 8);
        cancel.requestFocus();
    }


    /**
     * El teclado de Android TV (LeanbackIME) a veces cierra con "Done" sin avisar a la app. Mientras el campo esté en
     * pantalla se revisa si el teclado se cerró; si es así y el foco sigue en el campo, pasa a {@code next}
     * (el botón Crear, el primer resultado…), para que con OK se termine la acción.
     */
    private void whenKeyboardCloses(EditText field, java.util.function.Supplier<View> next) {
        final boolean[] shown = {false};
        Runnable check = new Runnable() {
            @Override public void run() {
                if (!field.isAttachedToWindow()) return;
                android.view.WindowInsets insets = field.getRootWindowInsets();
                boolean visible = insets != null && insets.isVisible(android.view.WindowInsets.Type.ime());
                if (shown[0] && !visible && field.hasFocus()) {
                    View target = next.get();
                    if (target != null && target.isAttachedToWindow()) target.requestFocus();
                }
                shown[0] = visible;
                field.postDelayed(this, 250);
            }
        };
        field.post(check);
        // "Done", "Buscar" o Enter: se hace lo mismo que con el teclado cerrado
        field.setOnKeyListener((view, code, event) -> {
            if (event.getAction() != KeyEvent.ACTION_UP) return false;
            if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
            View target = next.get();
            if (target != null) target.requestFocus();
            return target != null;
        });
    }

    /** Primer control enfocable dentro de un contenedor (o null). */
    private static View firstFocusable(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            if (child.isFocusable()) return child;
            if (child instanceof ViewGroup) {
                View inner = firstFocusable((ViewGroup) child);
                if (inner != null) return inner;
            }
        }
        return null;
    }

    /** Nombre de un perfil nuevo (id null) o de uno existente. */
    private void showProfileName(String id) {
        LinearLayout panel = overlay.panel(560, false, null);
        anchorTop(panel); // arriba: el teclado en pantalla no tapa el botón
        heading(panel, id == null ? "Nuevo perfil" : "Cambiar nombre");
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        int color = id == null ? Profiles.COLORS[profiles.ids().size() % Profiles.COLORS.length] : profiles.color(id);
        Profiles.Avatar preview = new Profiles.Avatar(this);
        preview.bind(id == null ? "?" : profiles.name(id), color);
        line.addView(preview, new LinearLayout.LayoutParams(dp(56), dp(56)));
        EditText name = field("Nombre");
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(20)});
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        if (id != null) {
            name.setText(profiles.name(id));
            name.setSelection(name.getText().length());
        }
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1);
        nameParams.setMarginStart(dp(16));
        line.addView(name, nameParams);
        addSpaced(panel, line, 14);
        TextView confirm = button(id == null ? "Crear perfil" : "Guardar", () -> {});
        Runnable update = () -> {
            String value = name.getText().toString().trim();
            preview.bind(value.isEmpty() ? "?" : value, color);
            preview.invalidate();
            confirm.setAlpha(value.isEmpty() ? .5f : 1f);
        };
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { update.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
        Runnable save = () -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) { notifyUser("Escribe un nombre"); return; }
            for (String other : profiles.ids()) {
                if (!other.equals(id) && plain(profiles.name(other)).equals(plain(value))) {
                    notifyUser("Ya hay un perfil llamado " + profiles.name(other));
                    return;
                }
            }
            if (id == null) {
                String created = profiles.create(value);
                switchProfile(created);
            } else {
                profiles.rename(id, value);
                overlay.closeAll();
                bindProfileEntry();
                notifyUser("Perfil guardado");
            }
        };
        confirm.setOnClickListener(view -> { Motion.press(confirm, 1.04f); save.run(); });
        name.setOnEditorActionListener((view, action, event) -> { save.run(); return true; });
        addSpaced(panel, confirm, 14);
        if (id == null) addSpaced(panel, text("Tendrá sus propios favoritos, orden de apps y fondo. El color se cambia "
            + "después en Editar perfiles.", Theme.LABEL, Theme.TEXT_TERTIARY, false), 10);
        update.run();
        whenKeyboardCloses(name, () -> confirm);
        name.requestFocus();
    }

    private void showSwitcher() {
        if (switcherOpen) return;
        switcherOpen = true;
        Map<String, Integer> recent = tasks.recent();
        // Recién creada la actividad, la lista de apps aún se carga en segundo plano: se lee aquí para no mostrar vacío.
        if (apps.isEmpty()) apps = Apps.load(getPackageManager(), getPackageName());
        LinearLayout content = overlay.panel(900, false, () -> switcherOpen = false);
        heading(content, "Apps abiertas");
        // Siempre a la vista cuando falta un permiso: la lista es aproximada y se dice por qué.
        if (tasks.source == Tasks.Source.HISTORY) {
            addSpaced(content, text("Sin permiso de tareas ni acceso de uso: se muestran las apps abiertas desde Butake "
                + "y las que se vieron con la barra del mouse activa.", Theme.LABEL, Theme.TEXT_SECONDARY, false), 6);
            addSpaced(content, button("Permitir acceso de uso a Butake OS",
                () -> { overlay.closeAll(); open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }), 8);
        } else if (tasks.source == Tasks.Source.USAGE) {
            addSpaced(content, text("Sin permiso de tareas del sistema: se muestran las apps usadas en las últimas 12 horas.",
                Theme.LABEL, Theme.TEXT_SECONDARY, false), 6);
        }
        HorizontalScrollView carousel = new HorizontalScrollView(this);
        carousel.setHorizontalScrollBarEnabled(false);
        carousel.setOverScrollMode(View.OVER_SCROLL_NEVER);
        carousel.setClipToPadding(false);
        carousel.setClipChildren(false);
        LinearLayout items = new LinearLayout(this);
        items.setClipChildren(false);
        items.setClipToPadding(false);
        items.setPadding(0, dp(20), 0, dp(12));
        carousel.addView(items);
        addSpaced(content, carousel, 8);
        int width = Math.min(dp(400), home.getWidth() * 40 / 100);
        // Margen a ambos lados para que la primera y la última tarjeta también queden centradas.
        int panelInner = Math.min(dp(900), home.getWidth() - dp(48)) - dp(48);
        int side = Math.max(0, (panelInner - width) / 2);
        carousel.setPadding(side, 0, side, 0);
        View start = switcherCard("Inicio", null, width, carousel, items,
            () -> { overlay.closeAll(); restoreFocus(true); });
        items.addView(start);
        View desired = start;
        for (Map.Entry<String, Integer> task : recent.entrySet()) {
            Apps.Entry entry = findApp(task.getKey());
            if (entry == null) continue;
            int taskId = task.getValue();
            View tile = switcherCard(entry.title, entry, width, carousel, items, () -> {
                overlay.closeAll();
                if (taskId < 0) { launch(entry, null); return; }
                try { tasks.manager.moveTaskToFront(taskId, 0); }
                catch (SecurityException unavailable) { launch(entry, null); }
            });
            tile.setOnKeyListener((view, key, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (key == KeyEvent.KEYCODE_DPAD_UP) { dismissTask(entry, items, tile, start); return true; }
                if (key == KeyEvent.KEYCODE_DPAD_DOWN) { showTaskActions(entry, items, tile, start); return true; }
                return false;
            });
            tile.setOnTouchListener(new View.OnTouchListener() {
                float y;
                @Override public boolean onTouch(View view, MotionEvent event) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) y = event.getY();
                    if (event.getActionMasked() == MotionEvent.ACTION_UP && y - event.getY() > dp(48)) {
                        dismissTask(entry, items, tile, start);
                        return true;
                    }
                    return false;
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.setMarginStart(dp(24));
            items.addView(tile, params);
            if (desired == start) desired = tile;
            ((AppCard) tile).setPlaying(Media.playing(media.selected())
                && entry.pkg.equals(media.selected().getPackageName()));
        }
        if (items.getChildCount() == 1) {
            addSpaced(content, text("No hay otras apps abiertas. Abre una desde Inicio y vuelve con doble Inicio.",
                Theme.BODY, Theme.TEXT_SECONDARY, false), 4);
        }
        addSpaced(content, text("Izquierda y derecha para elegir · OK para entrar · Arriba para cerrar la app",
            Theme.CREDIT + 2, Theme.TEXT_TERTIARY, false), 4);
        // Entra el carrusel completo; animar cada tarjeta por separado chocaba con su animación de foco.
        Motion.enter(items, 380, 1, dp(48), 0, Motion.SPRING);
        desired.requestFocus();
    }

    private View switcherCard(String label, Apps.Entry entry, int width, HorizontalScrollView carousel,
                              LinearLayout items, Runnable action) {
        AppCard card = new AppCard(this, label, entry == null ? getDrawable(R.drawable.butake) : entry.icon,
            entry == null ? null : entry.banner, null, width, false, action, focused -> carousel.post(() -> {
                if (!focused.hasFocus()) return;
                int offset = Math.max(0, focused.getLeft() + carousel.getPaddingLeft()
                    - (carousel.getWidth() - focused.getWidth()) / 2);
                if (Motion.enabled()) carousel.smoothScrollTo(offset, 0);
                else carousel.scrollTo(offset, 0);
                for (int i = 0; i < items.getChildCount(); i++) {
                    View item = items.getChildAt(i);
                    float scale = item == focused || !Motion.enabled() ? 1 : .86f;
                    item.animate().cancel();
                    item.animate().alpha(item == focused ? 1 : .7f).scaleX(scale).scaleY(scale)
                        .setDuration(Motion.duration(300)).setInterpolator(Motion.SPRING).withLayer();
                }
            }), () -> fastNavigation);
        card.setId(View.generateViewId());
        return card;
    }

    private void dismissTask(Apps.Entry entry, LinearLayout row, View tile, View fallback) {
        if (tile.getParent() != row || !tile.isEnabled()) return;
        media.pause(entry.pkg);
        tasks.dismiss(entry.pkg);
        tile.setEnabled(false);
        tile.animate().translationY(Motion.enabled() ? -tile.getHeight() * 1.2f : 0).alpha(0)
            .setDuration(Motion.duration(280)).setInterpolator(Motion.EASE_IN)
            .withEndAction(() -> { row.removeView(tile); fallback.requestFocus(); });
    }

    private void showTaskActions(Apps.Entry entry, LinearLayout items, View tile, View start) {
        LinearLayout actions = overlay.panel(420, false, null);
        heading(actions, entry.title);
        TextView info = button("Información de la app", () -> open(appDetails(entry)));
        addSpaced(actions, info, 12);
        addSpaced(actions, button("Cerrar", () -> {
            overlay.pop();
            dismissTask(entry, items, tile, start);
        }), 8);
        info.requestFocus();
    }

    private void editApp(Apps.Entry entry) {
        if (overlay.open()) return;
        LinearLayout panel = overlay.panel(460, false, null);
        heading(panel, entry.title);
        boolean pinned = favoritesShown.contains(entry.pkg);
        TextView firstAction = null;
        if (!pinned) {
            firstAction = button("Mover", () -> {
                overlay.pop();
                showMove(entry);
            });
            addSpaced(panel, firstAction, 12);
        }
        TextView favorite = button(pinned ? "Quitar de favoritos" : "Agregar a favoritos", () -> {
            List<String> favorites = preferenceList("favorites");
            List<String> excluded = preferenceList("unfavorites");
            favorites.remove(entry.pkg);
            excluded.remove(entry.pkg);
            if (pinned) excluded.add(entry.pkg);
            else {
                favorites.add(0, entry.pkg);
                if (favorites.size() > 2) excluded.add(favorites.remove(2));
            }
            appearance.edit().putString(profiles.key("favorites"), String.join(",", favorites))
                .putString(profiles.key("unfavorites"), String.join(",", excluded)).apply();
            overlay.pop();
            renderGrid();
        });
        addSpaced(panel, favorite, firstAction == null ? 12 : 8);
        if (firstAction == null) firstAction = favorite;
        addSpaced(panel, button("Información de la app", () -> {
            overlay.closeAll();
            open(appDetails(entry));
        }), 8);
        if (!systemApp(entry.pkg)) {
            addSpaced(panel, button("Desinstalar", () -> {
                overlay.closeAll();
                open(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + entry.pkg)));
            }), 8);
        }
        firstAction.requestFocus();
    }

    private boolean systemApp(String pkg) {
        try {
            return (getPackageManager().getApplicationInfo(pkg, 0).flags
                & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return true;
        }
    }

    private void showMove(Apps.Entry entry) {
        // Orden: favoritos (fijos arriba), luego apps de TV, luego apps de teléfono. Se mueve dentro de su sección.
        draftOrder = new ArrayList<>(favoritesShown);
        List<String> phone = new ArrayList<>();
        for (Apps.Entry app : sortedApps()) {
            if (favoritesShown.contains(app.pkg)) continue;
            if (app.television) draftOrder.add(app.pkg); else phone.add(app.pkg);
        }
        draftOrder.addAll(phone);
        movingPackage = entry.pkg;
        selectedCard = entry.pkg;
        renderGrid();
        notifyUser("Mueve con las flechas · OK para guardar · Atrás para cancelar");
    }

    private boolean handleMove(int key) {
        if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            finishMove(key != KeyEvent.KEYCODE_BACK);
            return true;
        }
        int step = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
            : key == KeyEvent.KEYCODE_DPAD_UP ? -5 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 5 : 0;
        if (step == 0) return true;
        Apps.Entry moving = findApp(movingPackage);
        if (moving == null) { finishMove(false); return true; }
        List<String> section = new ArrayList<>();
        for (String pkg : draftOrder) {
            Apps.Entry app = findApp(pkg);
            if (app != null && !favoritesShown.contains(pkg) && app.television == moving.television) section.add(pkg);
        }
        int from = section.indexOf(movingPackage);
        int to = Math.max(0, Math.min(section.size() - 1, from + step));
        View current = cards.get(movingPackage);
        if (from == to) {
            if (current != null && Motion.enabled()) Motion.press(current, 1);
            return true;
        }
        section.remove(from);
        section.add(to, movingPackage);
        List<String> rebuilt = new ArrayList<>(favoritesShown);
        List<String> other = new ArrayList<>();
        for (String pkg : draftOrder) {
            Apps.Entry app = findApp(pkg);
            if (app != null && !favoritesShown.contains(pkg) && app.television != moving.television) other.add(pkg);
        }
        if (moving.television) { rebuilt.addAll(section); rebuilt.addAll(other); }
        else { rebuilt.addAll(other); rebuilt.addAll(section); }
        draftOrder = rebuilt;
        renderGrid();
        View moved = cards.get(movingPackage);
        if (moved != null) Motion.enter(moved, 220, 1.06f, -dp(16) * Integer.signum(step), 0, Motion.SPRING);
        return true;
    }

    private void finishMove(boolean keep) {
        if (keep) appearance.edit().putString(profiles.key("order"), String.join(",", draftOrder)).apply();
        draftOrder = null;
        movingPackage = null;
        renderGrid();
    }

    private List<String> preferenceList(String name) {
        List<String> values = new ArrayList<>();
        // Favoritos, orden y fondo son de cada perfil.
        for (String value : appearance.getString(profiles.key(name), "").split(",")) if (!value.isEmpty()) values.add(value);
        return values;
    }

    private void savePreferenceList(String name, List<String> values) {
        List<String> clean = new ArrayList<>();
        for (String value : values) clean.add(value.replace(",", " ").trim());
        appearance.edit().putString(profiles.key(name), String.join(",", clean)).apply();
    }

    private Apps.Entry findApp(String pkg) {
        for (Apps.Entry entry : apps) if (entry.pkg.equals(pkg)) return entry;
        return null;
    }

    private Intent appDetails(Apps.Entry entry) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + entry.pkg));
    }

    private void launch(Apps.Entry entry, View origin) {
        tasks.record(entry.pkg);
        media.guardResume(entry.pkg);
        if (origin == null || !Motion.enabled()) {
            openEntry(entry, origin);
            return;
        }
        origin.animate().cancel();
        origin.animate().scaleX(1.06f).scaleY(1.06f).setDuration(160).setInterpolator(Motion.EASE_OUT)
            .withEndAction(() -> {
                origin.setScaleX(1);
                origin.setScaleY(1);
                openEntry(entry, origin);
            });
    }

    /**
     * Abrir sin interrumpir, como Google TV, Tizen y tvOS: si la app está sonando se entra por su reproductor
     * (session activity); si ya tiene una tarea viva se trae al frente; solo si no, se lanza con el intent normal.
     */
    private void openEntry(Apps.Entry entry, View origin) {
        ActivityOptions options = origin == null || origin.getWidth() == 0 ? ActivityOptions.makeBasic()
            : ActivityOptions.makeScaleUpAnimation(origin, 0, 0, origin.getWidth(), origin.getHeight());
        MediaController controller = media.controllerFor(entry.pkg);
        if (controller != null && Media.playing(controller) && sendSessionActivity(controller, options)) return;
        Integer task = tasks.liveTask(entry.pkg);
        if (task != null) {
            try {
                tasks.manager.moveTaskToFront(task, 0, options.toBundle());
                return;
            } catch (SecurityException unavailable) { /* Se lanza normalmente. */ }
        }
        try {
            startActivity(entry.launch, options.toBundle());
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            notifyUser("Esta opción no está disponible.");
        }
    }

    private boolean sendSessionActivity(MediaController controller, ActivityOptions options) {
        android.app.PendingIntent player = controller.getSessionActivity();
        if (player == null) return false;
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        }
        try {
            player.send(this, 0, null, null, null, null, options.toBundle());
            return true;
        } catch (android.app.PendingIntent.CanceledException expired) {
            return false;
        }
    }

    private void refreshMedia() {
        if (heroMedia == null) return;
        MediaController selected = media.selected();
        boolean playing = Media.playing(selected);
        long now = SystemClock.elapsedRealtime();
        if (playing) lastPlayingAt = now;
        for (Map.Entry<String, View> card : cards.entrySet()) {
            ((AppCard) card.getValue()).setPlaying(playing && card.getKey().equals(selected.getPackageName()));
        }
        MediaMetadata metadata = selected == null ? null : selected.getMetadata();
        String key = metadata == null ? null : selected.getPackageName() + ":" + metadata.getDescription();
        updateArtwork(key, Media.artwork(selected));
        // Solo ocupa el Top Shelf si suena o sonó hace poco: una sesión pausada hace horas no lo secuestra.
        boolean show = selected != null && (playing || lastPlayingAt > 0 && now - lastPlayingAt < RECENT_PLAYBACK);
        if (show) heroPlayer.bind(selected);
        boolean shown = heroMedia.getVisibility() == View.VISIBLE;
        if (show != shown) {
            boolean hadFocus = heroMedia.hasFocus();
            heroMedia.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show && !gridExpanded) Motion.enter(heroMedia, 450, 1, 0, dp(8), Motion.EASE_IN_OUT);
            if (hadFocus && !show) restoreFocus(true);
        }
        heroTitle.setVisibility(show ? View.GONE : View.VISIBLE);
        heroDetail.setVisibility(!show && heroDetail.getText().length() > 0 ? View.VISIBLE : View.GONE);
        refreshControlMedia();
        linkMedia();
    }

    private void refreshControlMedia() {
        if (controlMedia == null) return;
        MediaController selected = media.selected();
        if (selected != null) {
            if (controlPlayer == null) {
                controlMedia.removeAllViews();
                controlPlayer = new NowPlaying(this, false, mediaActions);
                controlMedia.addView(controlPlayer);
            }
            controlPlayer.bind(selected);
        } else {
            controlPlayer = null;
            controlMedia.removeAllViews();
            if (!media.hasAccess()) controlMedia.addView(mediaAccess());
        }
        controlMedia.setVisibility(controlMedia.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void updateArtwork(String key, Bitmap cover) {
        if (!java.util.Objects.equals(key, artworkKey) || (cover == null) != (lastArtwork == null)) {
            artworkKey = key;
            lastArtwork = cover;
            int generation = ++artworkGeneration;
            if (cover == null) musicBackdrop.setImageDrawable(null);
            else worker.execute(() -> {
                Bitmap backdrop = Blur.background(cover);
                runOnUiThread(() -> {
                    if (isDestroyed() || generation != artworkGeneration) return;
                    musicBackdrop.setImageBitmap(backdrop);
                    showMusicBackdrop();
                });
            });
        }
        showMusicBackdrop();
    }

    /** Arriba desde la fila superior: controles de música si se ven; si no, el reloj (Centro de control). */
    private void linkMedia() {
        if (focusRows.isEmpty() || heroPlayer == null || controlEntry == null) return;
        boolean shown = heroMedia.getVisibility() == View.VISIBLE;
        int firstId = first == null ? View.NO_ID : first.getId();
        int up = shown ? heroPlayer.playPause.getId() : controlEntry.getId();
        for (View card : focusRows.get(0)) card.setNextFocusUpId(up);
        heroPlayer.setVertical(controlEntry.getId(), firstId);
        for (View pill : new View[]{searchEntry, profileEntry, controlEntry}) {
            pill.setNextFocusDownId(shown ? heroPlayer.playPause.getId() : firstId);
        }
    }

    private void endScan() {
        MediaController controller = scanning;
        scanning = null;
        if (controller != null) controller.getTransportControls().play();
    }

    private View mediaAccess() {
        return button("Activa el acceso a notificaciones para controlar la música",
            () -> open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
    }

    private void showBackgrounds() {
        if (importingPhoto) { notifyUser("Guardando la foto…"); return; }
        String owner = profiles.current();
        Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
        String selected = appearance.getString(profiles.key("background"), ORIGINAL);
        String inUse = PHOTO.equals(selected) ? gallery.current() : "";
        LinearLayout list = overlay.panel(760, false,
            () -> applyBackground(appearance.getString(profiles.key("background"), ORIGINAL)));
        heading(list, "Fondo");
        View focus = null;

        // Fondos de Butake y "Agregar foto"
        LinearLayout previews = new LinearLayout(this);
        previews.setClipChildren(false);
        String[] modes = {ORIGINAL, DARK, "add"};
        String[] labels = {"Valle de la Luna", "Oscuro", "Agregar foto"};
        int thumbWidth = Math.min(dp(220), (home.getWidth() - dp(96)) / 3);
        for (int i = 0; i < modes.length; i++) {
            String mode = modes[i];
            LinearLayout preview = column();
            preview.setClipChildren(false);
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(Theme.gradient(this, 0xff16181c, Theme.BACKGROUND, Theme.CARD));
            thumb.setClipToOutline(true);
            if (ORIGINAL.equals(mode)) worker.execute(() -> {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 8;
                Bitmap small = BitmapFactory.decodeResource(getResources(), R.drawable.atacama, options);
                runOnUiThread(() -> { if (small != null) thumb.setImageBitmap(small); });
            });
            FrameLayout frame = new FrameLayout(this);
            frame.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
            if ("add".equals(mode)) frame.addView(new Glyph(this, "add"), new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
            if (mode.equals(selected)) frame.addView(checkBadge(), badgeParams());
            preview.addView(frame, new LinearLayout.LayoutParams(-1, thumbWidth * 9 / 16));
            TextView action = button(labels[i], () -> {
                if ("add".equals(mode)) {
                    if (gallery.ids().size() >= Gallery.MAX) notifyUser("La galería guarda " + Gallery.MAX
                        + " fotos: al agregar una se borra la más antigua.");
                    showPhotoSource();
                } else {
                    appearance.edit().putString(profiles.key("background"), mode).apply();
                    overlay.pop();
                }
            });
            action.setOnFocusChangeListener((view, focused) -> {
                styleButton(action, focused);
                if (focused && !"add".equals(mode)) applyBackground(mode);
            });
            addSpaced(preview, action, 8);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) params.setMarginStart(dp(12));
            previews.addView(preview, params);
            if (mode.equals(selected)) focus = action;
        }
        addSpaced(list, previews, 16);

        // Tus fotos: miniaturas de la galería del perfil
        List<String> ids = gallery.ids();
        if (!ids.isEmpty()) {
            addSpaced(list, sectionTitle("Tus fotos"), 20);
            addSpaced(list, text("OK: usar de fondo  ·  Mantén OK: encuadrar o borrar",
                Theme.LABEL, Theme.TEXT_TERTIARY, false), 2);
            LinearLayout row = null;
            int perRow = 4;
            int tileWidth = (dp(760) - dp(48) - dp(12) * (perRow - 1)) / perRow;
            for (int i = 0; i < ids.size(); i++) {
                if (i % perRow == 0) {
                    row = new LinearLayout(this);
                    row.setClipChildren(false);
                    addSpaced(list, row, i == 0 ? 10 : 12);
                }
                String id = ids.get(i);
                View tile = galleryTile(gallery, id, id.equals(inUse), tileWidth);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(tileWidth, tileWidth * 9 / 16);
                if (i % perRow > 0) params.setMarginStart(dp(12));
                row.addView(tile, params);
                if (id.equals(inUse)) focus = tile;
            }

            // Rotación
            addSpaced(list, sectionTitle("Cambiar de foto solo"), 20);
            if (ids.size() < 2) {
                addSpaced(list, text("Agrega dos o más fotos para que el fondo vaya cambiando.",
                    Theme.LABEL, Theme.TEXT_SECONDARY, false), 4);
            } else {
                LinearLayout choices = new LinearLayout(this);
                String rotation = gallery.rotation();
                String[] values = {Gallery.OFF, Gallery.HOUR, Gallery.DAY};
                String[] names = {"No", "Cada hora", "Cada día"};
                for (int i = 0; i < values.length; i++) {
                    String value = values[i];
                    boolean on = value.equals(rotation);
                    TextView choice = button(on ? names[i] + " · activo" : names[i], () -> {
                        gallery.setRotation(value);
                        if (!Gallery.OFF.equals(value)) {
                            // Empieza ya con las fotos de la galería si el fondo era otro.
                            if (!PHOTO.equals(appearance.getString(profiles.key("background"), ORIGINAL))) {
                                String first = gallery.current().isEmpty() ? gallery.ids().get(0) : gallery.current();
                                usePhoto(owner, first, false);
                            }
                            notifyUser(Gallery.HOUR.equals(value) ? "El fondo cambiará cada hora" : "El fondo cambiará cada día");
                        } else {
                            notifyUser("El fondo queda fijo");
                        }
                        overlay.pop();
                        showBackgrounds();
                    });
                    choice.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
                    if (i > 0) params.setMarginStart(dp(12));
                    choices.addView(choice, params);
                }
                addSpaced(list, choices, 8);
            }
        }
        if (focus != null) focus.requestFocus();
    }

    private View checkBadge() {
        FrameLayout badge = new FrameLayout(this) {
            @Override public boolean isFocused() { return true; }
        };
        badge.setBackground(Theme.round(this, Theme.GLASS_FILL_FOCUSED, Theme.PILL));
        badge.addView(new Glyph(this, "check"), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        return badge;
    }

    private FrameLayout.LayoutParams badgeParams() {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.END);
        params.setMargins(0, dp(8), dp(8), 0);
        return params;
    }

    /** Miniatura de una foto de la galería: al enfocarla se ve de fondo; OK la deja; mantener OK, opciones. */
    private View galleryTile(Gallery gallery, String id, boolean inUse, int width) {
        String owner = profiles.current();
        FrameLayout tile = new FrameLayout(this);
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setDefaultFocusHighlightEnabled(false);
        tile.setContentDescription(inUse ? "Foto en uso" : "Foto de la galería");
        tile.setBackground(Theme.round(this, 0x1affffff, Theme.CARD));
        tile.setClipToOutline(true);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
        if (inUse) tile.addView(checkBadge(), badgeParams());
        View ring = new View(this);
        ring.setVisibility(View.INVISIBLE);
        GradientDrawable outline = new GradientDrawable();
        outline.setCornerRadius(dp(Theme.CARD));
        outline.setStroke(dp(3), 0xffffffff);
        ring.setBackground(outline);
        tile.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        worker.execute(() -> {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 8;
            Bitmap small = BitmapFactory.decodeFile(gallery.crop(id).getPath(), options);
            runOnUiThread(() -> { if (small != null) thumb.setImageBitmap(small); });
        });
        tile.setOnFocusChangeListener((view, focused) -> {
            ring.setVisibility(focused ? View.VISIBLE : View.INVISIBLE);
            tile.animate().cancel();
            tile.animate().scaleX(focused ? 1.06f : 1).scaleY(focused ? 1.06f : 1).translationZ(focused ? dp(12) : 0)
                .setDuration(Motion.duration(focused ? 240 : 160)).setInterpolator(focused ? Motion.SPRING : Motion.EASE_OUT);
            if (focused) previewFile(gallery.crop(id));
        });
        tile.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        tile.setOnClickListener(view -> {
            Motion.press(tile, 1.04f);
            overlay.pop();
            usePhoto(owner, id, false);
        });
        Runnable options = () -> showPhotoOptions(gallery, id);
        tile.setOnLongClickListener(view -> { options.run(); return true; });
        tile.setOnContextClickListener(view -> { options.run(); return true; });
        return tile;
    }

    private void showPhotoOptions(Gallery gallery, String id) {
        String owner = profiles.current();
        LinearLayout panel = overlay.panel(480, false, null);
        heading(panel, "Foto");
        TextView use = button("Usar de fondo", () -> { overlay.closeAll(); usePhoto(owner, id, true); });
        addSpaced(panel, use, 14);
        addSpaced(panel, button("Encuadrar", () -> { overlay.closeAll(); usePhoto(owner, id, false);
            home.postDelayed(() -> showCropEditor(id), 300); }), 10);
        addSpaced(panel, button("Borrar de la galería", () -> {
            boolean wasCurrent = id.equals(gallery.current())
                && PHOTO.equals(appearance.getString(profiles.key("background"), ORIGINAL));
            gallery.remove(id);
            overlay.closeAll();
            if (wasCurrent) {
                String next = gallery.current();
                if (next.isEmpty()) {
                    appearance.edit().putString(profiles.key("background"), ORIGINAL).apply();
                    applyBackground(ORIGINAL);
                } else {
                    usePhoto(owner, next, false);
                }
            }
            notifyUser("Foto borrada");
            showBackgrounds();
        }), 10);
        use.requestFocus();
    }

    /** Vista previa de una foto de la galería al recorrerlas (al cerrar el panel vuelve el fondo guardado). */
    private void previewFile(File file) {
        int generation = ++backgroundGeneration;
        worker.execute(() -> {
            Bitmap image = BitmapFactory.decodeFile(file.getPath());
            if (image == null) return;
            Bitmap glass = Blur.background(image);
            runOnUiThread(() -> {
                if (isDestroyed() || generation != backgroundGeneration) return;
                landscape.setImageBitmap(image);
                blurred.setImageBitmap(glass);
                credit.setVisibility(View.GONE);
            });
        });
    }

    private void applyBackground(String mode) {
        int generation = ++backgroundGeneration;
        credit.setVisibility(ORIGINAL.equals(mode) ? View.VISIBLE : View.GONE);
        worker.execute(() -> {
            Bitmap image = null;
            if (PHOTO.equals(mode)) {
                try (java.io.InputStream input = backgroundFile.openRead()) {
                    image = BitmapFactory.decodeStream(input);
                } catch (IOException unavailable) { /* Use the original landscape. */ }
            }
            boolean fallback = PHOTO.equals(mode) && image == null;
            if (ORIGINAL.equals(mode) || fallback) image = BitmapFactory.decodeResource(getResources(), R.drawable.atacama);
            Bitmap original = image;
            Bitmap glass = original == null ? null : Blur.background(original);
            runOnUiThread(() -> {
                if (isDestroyed() || generation != backgroundGeneration) return;
                landscape.setImageBitmap(original);
                blurred.setImageBitmap(glass);
                credit.setVisibility(ORIGINAL.equals(mode) || fallback ? View.VISIBLE : View.GONE);
                Motion.enter(landscape, 300, 1, 0, 0, Motion.EASE_IN_OUT);
                if (original != null && Motion.enabled()) {
                    landscape.animate().withEndAction(this::animateLandscape);
                }
            });
        });
    }

    private boolean kenBurnsOut = true;

    /** Ken Burns: acercamiento lento con un desplazamiento suave que alterna de lado, como un salvapantallas. */
    private void animateLandscape() {
        if (isDestroyed() || !Motion.enabled() || landscape.getDrawable() == null) return;
        kenBurnsOut = !kenBurnsOut;
        float scale = kenBurnsOut ? 1f : 1.07f;
        float drift = kenBurnsOut ? 0f : home.getWidth() * .018f * (landscape.getTranslationX() > 0 ? -1 : 1);
        landscape.animate().scaleX(scale).scaleY(scale).translationX(drift).setDuration(16000)
            .setInterpolator(Motion.EASE_IN_OUT)
            .withEndAction(this::animateLandscape);
    }

    private void showSystem() {
        Map<String, String> status = readStatus();
        LinearLayout panel = overlay.panel(640, false, null);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.butake);
        header.addView(logo, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView name = text("Butake OS", Theme.TITLE, Theme.TEXT_PRIMARY, true);
        name.setPadding(dp(16), 0, 0, 0);
        header.addView(name);
        panel.addView(header);
        // Versión con la fecha de la imagen: lo que sirve para saber si un equipo está al día.
        String built = new java.text.SimpleDateFormat("d 'de' MMMM yyyy", new java.util.Locale("es", "CL"))
            .format(new java.util.Date(android.os.Build.TIME));
        statusRow(panel, "Versión", "Android " + android.os.Build.VERSION.RELEASE + " · imagen del " + built);
        String model = android.os.Build.MODEL;
        String product = Setup.systemProperty("ro.product.name");
        statusRow(panel, "Equipo", product.isEmpty() || product.equals(model) ? model : product);
        String address = localAddress();
        String kind = Setup.networkKind(this);
        statusRow(panel, "Red", address == null ? "Sin conexión"
            : (kind.isEmpty() ? "" : kind + " · ") + address);
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        getSystemService(android.app.ActivityManager.class).getMemoryInfo(memory);
        android.os.StatFs disk = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        statusRow(panel, "Memoria y espacio", String.format(java.util.Locale.ROOT, "%.0f GB de RAM · %.0f GB libres de %.0f GB",
            memory.totalMem / 1e9, disk.getAvailableBytes() / 1e9, disk.getTotalBytes() / 1e9));
        String running = status.getOrDefault("CURRENT_SLOT", "a").toUpperCase(java.util.Locale.ROOT);
        String active = status.getOrDefault("ACTIVE_SLOT", status.getOrDefault("CURRENT_SLOT", "a")).toUpperCase(java.util.Locale.ROOT);
        String pending = status.getOrDefault("PENDING_SLOT", "");
        statusRow(panel, "Sistema instalado", running.equals(active) && pending.isEmpty() ? "Ranura " + running
            : "Ranura " + running + " (al reiniciar: " + (pending.isEmpty() ? active : pending.toUpperCase(java.util.Locale.ROOT)) + ")");
        // Pantalla: TV (HDMI) o panel del notebook. Cambiarla reinicia el equipo (lo hace butake-ota, que es root).
        boolean onTv = "externa".equals(Setup.systemProperty("debug.butake.pantalla"));
        LinearLayout screen = statusRow(panel, "Pantalla", onTv ? "TV por HDMI" : "Pantalla del notebook");
        makeActionable(screen, onTv ? "Usar la pantalla del notebook (reinicia)" : "Usar la TV conectada por HDMI (reinicia)",
            () -> changeScreen(!onTv));
        LinearLayout updates = statusRow(panel, "Actualizaciones", updateStatus());
        if (updater != null && !updater.prepared().isEmpty()) {
            makeActionable(updates, "Reiniciar e instalar la actualización", this::restartForUpdate);
        } else if (updater != null && !updater.url().isEmpty() && !updater.running()) {
            makeActionable(updates, "Buscar actualizaciones ahora", () -> {
                updater.check(() -> runOnUiThread(() -> notifyUser(updateStatus())));
                notifyUser("Buscando actualizaciones…");
            });
        }
        String gsf = gsfId();
        if (gsf.isEmpty()) gsf = status.getOrDefault("GSF_ID", "");
        String id = gsf;
        LinearLayout gsfRow = statusRow(panel, "ID de Google (GSF)", id.isEmpty() ? "Aún no disponible" : id);
        if (!id.isEmpty()) {
            // La fila del ID se puede abrir: lo muestra en grande, con la dirección de registro y para copiarlo.
            makeActionable(gsfRow, "Ver el ID de Google en grande", () -> showGsf(id));
            addSpaced(panel, text("Si Google Play no funciona o no muestra algunas apps, registra este ID en "
                + "google.com/android/uncertified con tu cuenta de Google. Elige la fila para verlo en grande.",
                Theme.LABEL, Theme.TEXT_SECONDARY, false), 8);
        } else {
            addSpaced(panel, text("Aparece cuando Google Play Services termina de iniciar con internet.",
                Theme.LABEL, Theme.TEXT_SECONDARY, false), 8);
        }
        TextView guide = button("Prepara tu Butake OS", this::showWelcome);
        addSpaced(panel, guide, 16);
        TextView install = button("Instalar APK desde almacenamiento o USB", this::chooseApk);
        addSpaced(panel, install, 8);
        addSpaced(panel, button("Ajustes de Android TV", () -> open(new Intent(Settings.ACTION_SETTINGS))), 8);
        addSpaced(panel, text("Foto del Valle de la Luna: " + CREDIT.replace("Valle de la Luna · ", ""),
            Theme.CREDIT, Theme.TEXT_TERTIARY, false), 12);
        guide.requestFocusFromTouch();
    }

    /** GSF ID decimal, el que pide Google para registrar dispositivos con Android personalizado. */
    private String gsfId() {
        String id = Setup.gsfId(this);
        return id.isEmpty() ? Setup.cachedGsfId(this) : id;
    }

    private boolean resolvingGsf;

    /** Lee el GSF ID en segundo plano (puede tardar) y actualiza la guía si está abierta. */
    private void resolveGsf() {
        if (resolvingGsf) return;
        resolvingGsf = true;
        String before = Setup.cachedGsfId(this);
        Setup.resolveGsfId(this, id -> {
            resolvingGsf = false;
            if (isDestroyed() || id.equals(before)) return;
            if (welcomeSteps != null) renderWelcome(false);
        });
    }

    /** ID de Google en grande: para leerlo desde el sillón y escribirlo en el teléfono o el computador. */
    private void showGsf(String id) {
        LinearLayout panel = overlay.panel(700, false, null);
        heading(panel, "ID del dispositivo (GSF)");
        TextView big = text(Setup.grouped(id), 40, Theme.TEXT_PRIMARY, true);
        big.setLetterSpacing(.06f);
        big.setTextIsSelectable(false);
        big.setContentDescription(id);
        addSpaced(panel, big, 14);
        addSpaced(panel, text("Sin espacios: " + id, Theme.BODY, Theme.TEXT_SECONDARY, false), 4);
        addSpaced(panel, text("Google exige registrar los equipos con Android propio para que Google Play funcione. "
            + "Desde tu teléfono o computador entra a", Theme.BODY, Theme.TEXT_SECONDARY, false), 18);
        addSpaced(panel, text(Setup.UNCERTIFIED, Theme.ROW, Theme.TEXT_PRIMARY, true), 4);
        addSpaced(panel, text("inicia sesión con la misma cuenta de Google de la TV, escribe este número y espera unos "
            + "minutos. Después reinicia Butake OS.", Theme.BODY, Theme.TEXT_SECONDARY, false), 4);
        LinearLayout actions = new LinearLayout(this);
        actions.setClipChildren(false);
        TextView copy = button("Copiar ID", () -> copyGsf(id));
        copy.setGravity(Gravity.CENTER);
        actions.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(0, -2, 1);
        closeParams.setMarginStart(dp(10));
        TextView qr = button("Mostrar código QR", () -> showQr(id));
        qr.setGravity(Gravity.CENTER);
        actions.addView(qr, closeParams);
        LinearLayout.LayoutParams lastParams = new LinearLayout.LayoutParams(0, -2, 1);
        lastParams.setMarginStart(dp(10));
        TextView close = button("Cerrar", overlay::pop);
        close.setGravity(Gravity.CENTER);
        actions.addView(close, lastParams);
        addSpaced(panel, actions, 18);
        copy.requestFocusFromTouch();
    }

    /** Dos códigos QR lado a lado: la página de registro de Google y el GSF ID, para hacerlo desde el teléfono. */
    private void showQr(String id) {
        LinearLayout panel = overlay.panel(820, false, null);
        panel.setPadding(dp(26), dp(20), dp(26), dp(20));
        heading(panel, "Escanea con tu teléfono");
        addSpaced(panel, text("Primero abre la página de registro e inicia sesión con la misma cuenta de la TV; "
            + "después escanea el ID y pégalo en el formulario.", Theme.LABEL, Theme.TEXT_SECONDARY, false), 4);
        LinearLayout codes = new LinearLayout(this);
        codes.setGravity(Gravity.CENTER_HORIZONTAL);
        codes.addView(qrCard(Setup.UNCERTIFIED, "Página de registro", "Escanéalo para abrir la página de registro"),
            new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1);
        second.setMarginStart(dp(20));
        codes.addView(qrCard(id, "ID " + Setup.grouped(id), "Escanéalo para copiar el ID en el teléfono"), second);
        addSpaced(panel, codes, 14);
        TextView close = button("Cerrar", overlay::pop);
        close.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(dp(220), -2);
        closeParams.gravity = Gravity.CENTER_HORIZONTAL;
        closeParams.topMargin = dp(14);
        panel.addView(close, closeParams);
        close.requestFocusFromTouch();
    }

    /** Código QR negro sobre blanco a escala entera (módulos nítidos, sin filtrado), con su título debajo. */
    private View qrCard(String value, String title, String detail) {
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        Qr qr = Qr.encode(value);
        int target = Math.min(dp(230), (home.getHeight() - dp(250)));
        int scale = Math.max(2, target / (qr.size + 8));
        Bitmap image = qr.bitmap(scale);
        BitmapDrawable drawable = new BitmapDrawable(getResources(), image);
        drawable.setFilterBitmap(false);
        drawable.setAntiAlias(false);
        ImageView picture = new ImageView(this);
        picture.setImageDrawable(drawable);
        picture.setScaleType(ImageView.ScaleType.CENTER);
        picture.setContentDescription("Código QR: " + title);
        // Marco blanco redondeado alrededor de la zona silenciosa, para que se vea como una tarjeta.
        picture.setBackground(Theme.round(this, 0xffffffff, 16));
        int frame = dp(6);
        picture.setPadding(frame, frame, frame, frame);
        card.addView(picture, new LinearLayout.LayoutParams(image.getWidth() + frame * 2, image.getHeight() + frame * 2));
        TextView name = text(title, Theme.ROW, Theme.TEXT_PRIMARY, true);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-2, -2);
        nameParams.topMargin = dp(10);
        card.addView(name, nameParams);
        TextView hint = text(detail, Theme.LABEL, Theme.TEXT_SECONDARY, false);
        hint.setGravity(Gravity.CENTER);
        card.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        return card;
    }

    private void copyGsf(String id) {
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) { notifyUser("No se pudo copiar."); return; }
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ID de Google (GSF)", id));
        notifyUser("ID copiado");
    }

    private LinearLayout welcomeSteps;
    private Object welcomeDefault;
    private TextView welcomeFinish;

    /** Se ofrece sola una vez por arranque, hasta completarla o descartarla con "Ahora no", "Listo" o Atrás. */
    private static boolean welcomeOffered;
    private final Runnable offerWelcome = () -> {
        if (welcomeOffered || isDestroyed()) return;
        // Con un panel abierto o reordenando, se vuelve a intentar al rato en vez de perder la oferta del arranque.
        if (overlay.open() || draftOrder != null) {
            home.removeCallbacks(this.offerWelcome);
            home.postDelayed(this.offerWelcome, 3000);
            return;
        }
        welcomeOffered = true;
        if (Setup.shouldOffer(this)) showWelcome();
    };

    private void dismissWelcome() {
        Setup.prefs(this).edit().putBoolean("cerrada", true).apply();
    }

    /** "Prepara tu Butake OS": red, cuenta de Google, registro del equipo y Google Play, con su estado. */
    private void showWelcome() {
        if (welcomeSteps != null) return;
        LinearLayout panel = overlay.panel(780, false, () -> {
            welcomeSteps = null;
            welcomeFinish = null;
        });
        panel.setPadding(dp(26), dp(20), dp(26), dp(18));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.butake);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(logo, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout titles = column();
        TextView title = text("Prepara tu Butake OS", 24, Theme.TEXT_PRIMARY, true);
        title.setAccessibilityHeading(true);
        titles.addView(title);
        titles.addView(text("Cinco pasos, en orden, para usar Google Play y tus apps en la TV.", Theme.BODY, Theme.TEXT_SECONDARY, false));
        LinearLayout.LayoutParams titlesParams = new LinearLayout.LayoutParams(0, -2, 1);
        titlesParams.setMarginStart(dp(14));
        header.addView(titles, titlesParams);
        panel.addView(header);
        welcomeSteps = column();
        welcomeSteps.setClipChildren(false);
        welcomeSteps.setClipToPadding(false);
        addSpaced(panel, welcomeSteps, 6);
        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setClipChildren(false);
        footer.addView(text("Puedes volver a abrir esta guía en Centro de control, Sistema.",
            Theme.LABEL - 1, Theme.TEXT_TERTIARY, false), new LinearLayout.LayoutParams(0, -2, 1));
        // Descartada o completada: ya no se abre sola. Se puede volver a abrir desde Sistema.
        welcomeFinish = button("Ahora no", () -> { dismissWelcome(); overlay.pop(); });
        welcomeFinish.setGravity(Gravity.CENTER);
        welcomeFinish.setMinWidth(dp(150));
        footer.addView(welcomeFinish);
        addSpaced(panel, footer, 10);
        renderWelcome(true);
    }

    /** Vuelve a leer el estado (al regresar de Ajustes o de Google Play) y redibuja los pasos. */
    private void renderWelcome(boolean focus) {
        if (welcomeSteps == null) return;
        View focused = getCurrentFocus();
        Object focusedTag = focused == null ? null : focused.getTag();
        welcomeSteps.removeAllViews();
        Setup.State network = Setup.network(this);
        Setup.State account = Setup.account(this);
        String gsf = gsfId();
        boolean registered = Setup.registered(this);
        boolean play = Setup.playInstalled(this);
        View firstAction = null;

        String kind = Setup.networkKind(this);
        String netDetail = network == Setup.State.DONE ? "Conectada a internet" + (kind.isEmpty() ? "" : " por " + kind) + "."
            : network == Setup.State.UNKNOWN ? "Hay red, pero aún no se confirma la salida a internet."
            : "Conecta un cable de red o elige una red Wi-Fi.";
        View netAction = network == Setup.State.DONE ? null
            : button("Ajustes de red", () -> open(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        stepRow(1, network, "Red", netDetail, null, netAction);
        if (netAction != null) { netAction.setTag("red"); firstAction = netAction; }

        // Orden que exige Google para equipos con Android propio: registrar el GSF ID, esperar a que lo aplique y recién
        // entonces iniciar sesión. Con la cuenta antes del registro, Google rechaza a Google Play y guarda ese rechazo.
        LinearLayout register = column();
        if (gsf.isEmpty()) resolveGsf();
        if (gsf.isEmpty()) {
            register.addView(text(network == Setup.State.PENDING ? "Aparece cuando la TV tenga internet (paso 1)."
                : "Aparece cuando Google Play Services termina de iniciar. Vuelve en unos minutos.",
                Theme.LABEL, Theme.TEXT_SECONDARY, false));
        } else {
            TextView id = text(Setup.grouped(gsf), 28, Theme.TEXT_PRIMARY, true);
            id.setLetterSpacing(.05f);
            id.setContentDescription("ID " + gsf);
            register.addView(id);
            if (!registered) addSpaced(register, text("Regístralo antes de iniciar sesión, desde el teléfono o computador, con la cuenta "
                + "que usarás en la TV:", Theme.LABEL, Theme.TEXT_SECONDARY, false), 2);
            if (!registered) addSpaced(register, text(Setup.UNCERTIFIED, Theme.LABEL + 1, Theme.TEXT_PRIMARY, true), 2);
        }
        LinearLayout registerActions = null;
        View registerFirst = null;
        if (!gsf.isEmpty()) {
            registerActions = column();
            TextView big = button("Ver en grande", () -> showGsf(gsf));
            big.setTag("gsf");
            registerActions.addView(big);
            registerFirst = big;
            if (!registered) {
                TextView qr = button("Mostrar código QR", () -> showQr(gsf));
                qr.setTag("qr");
                addSpaced(registerActions, qr, 8);
            }
            if (!registered) {
                TextView done = button("Ya lo registré", () -> {
                    Setup.markRegistered(this);
                    renderWelcome(true);
                });
                done.setTag("registrado");
                addSpaced(registerActions, done, 8);
                registerFirst = done;
            }
        }
        Setup.State registerState = registered ? Setup.State.DONE : Setup.State.PENDING;
        stepRow(2, registerState, "Registro del equipo en Google", gsf.isEmpty() ? "ID de Google (GSF) pendiente."
            : registered ? "Registrado. ID de Google (GSF):" : "ID de Google (GSF) de este equipo:",
            register, registerActions);
        if (firstAction == null && !registered && registerFirst != null) firstAction = registerFirst;

        long left = Setup.waitLeft(this);
        boolean accountPresent = account == Setup.State.DONE;
        Setup.State waitState = accountPresent || (registered && left == 0) ? Setup.State.DONE : Setup.State.PENDING;
        String waitDetail = accountPresent ? "Tu cuenta ya está en la TV."
            : !registered ? "Empieza cuando marques el registro (paso 2). Google tarda en aplicarlo."
            : left > 0 ? "Google está aplicando el registro. Podrás iniciar sesión en "
                + minutes(left) + ". Deja la TV encendida y con internet."
            : "Listo: Google ya tuvo tiempo de aplicar el registro.";
        waitClock = null;
        waitButton = null;
        waitBar = null;
        View clock = null;
        if (!accountPresent && registered && left > 0) {
            // Reloj grande: cuenta regresiva hasta poder iniciar sesión (se actualiza cada segundo).
            LinearLayout timer = column();
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.BOTTOM);
            waitClock = text(clock(left), 44, Theme.TEXT_PRIMARY, true);
            waitClock.setLetterSpacing(.04f);
            waitClock.setContentDescription("Faltan " + minutes(left) + " para iniciar sesión");
            line.addView(waitClock);
            TextView caption = text("para iniciar sesión", Theme.LABEL, Theme.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(-2, -2);
            captionParams.setMarginStart(dp(12));
            captionParams.bottomMargin = dp(9);
            line.addView(caption, captionParams);
            timer.addView(line);
            waitBar = new WaitBar(this);
            waitBar.progress = 1f - (float) left / Setup.ESPERA_MS;
            LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(dp(420), dp(6));
            barParams.topMargin = dp(4);
            timer.addView(waitBar, barParams);
            clock = timer;
            waitDetail = "Google está aplicando el registro de este equipo. Deja la TV encendida y con internet; "
                + "al terminar se habilita el paso 4.";
        }
        stepRow(3, waitState, "Espera de Google", waitDetail, clock, null);
        home.removeCallbacks(tickWelcome);
        if (waitClock != null) home.postDelayed(tickWelcome, 1000);

        boolean accountAllowed = Setup.accountAllowed(this);
        String accountDetail = accountPresent ? "Tu cuenta de Google ya está en la TV."
            : !registered ? "Disponible después del registro y la espera (pasos 2 y 3)."
            : !accountAllowed ? "Se habilita sola al terminar la espera."
            : account == Setup.State.PENDING ? "Ahora sí: agrega tu cuenta de Google."
            : "Si aún no la agregas, hazlo aquí.";
        View accountAction = accountPresent ? null
            : accountAllowed ? button("Agregar cuenta", () -> open(Setup.addAccount(this)))
            : registered ? waitButton = disabledButton("Disponible en " + minutes(left)) : null;
        stepRow(4, accountPresent ? Setup.State.DONE : account == Setup.State.UNKNOWN && accountAllowed
            ? Setup.State.UNKNOWN : Setup.State.PENDING, "Cuenta de Google", accountDetail, null, accountAction);
        if (accountAction != null && accountAllowed) {
            accountAction.setTag("cuenta");
            if (firstAction == null) firstAction = accountAction;
        }

        Setup.State playState = !play || !accountPresent ? Setup.State.PENDING
            : registered ? Setup.State.DONE : Setup.State.UNKNOWN;
        String playDetail = !play ? "Google Play no está instalado en esta imagen."
            : !accountPresent ? "Se abre cuando tu cuenta esté en la TV (paso 4)."
            : registered ? "Instala apps y juegos para tu TV. Si dice que no está certificado, revisa el paso 2."
            : "Ábrelo para comprobar que carga. Si dice que no está certificado, haz el paso 2.";
        View playAction = play && accountPresent ? button("Abrir Google Play", this::openPlayStore) : null;
        stepRow(5, playState, "Google Play", playDetail, null, playAction);
        if (playAction != null) {
            playAction.setTag("play");
            if (firstAction == null) firstAction = playAction;
        }

        boolean complete = Setup.complete(this);
        if (welcomeFinish != null) {
            welcomeFinish.setText(complete ? "Listo" : "Ahora no");
            welcomeFinish.setContentDescription(welcomeFinish.getText());
        }
        View preferred = firstAction == null || complete ? welcomeFinish : firstAction;
        Object previousDefault = welcomeDefault;
        welcomeDefault = preferred == null ? null : preferred.getTag();
        if (!focus && focusedTag == null) return;
        // Si el foco seguía en el paso sugerido antes, pasa al nuevo sugerido (por ejemplo, llegó el GSF ID).
        View target = focusedTag == null || focusedTag.equals(previousDefault) ? null : welcomeSteps.findViewWithTag(focusedTag);
        if (target == null) target = preferred;
        // Desde el mouse la ventana queda en modo táctil y requestFocus no resalta nada: se sale de ese modo.
        if (target != null) target.requestFocusFromTouch();
    }

    /** Un paso: indicador de estado, título y detalle a la izquierda; acciones a la derecha. */
    private void stepRow(int number, Setup.State state, String title, String detail, View extra, View action) {
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(dp(14), dp(9), dp(12), dp(9));
        row.setBackground(Theme.round(this, state == Setup.State.DONE ? 0x0fffffff : 0x1affffff, 20));
        row.addView(new StepDot(this, number, state), new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout words = column();
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text(title, Theme.ROW, Theme.TEXT_PRIMARY, true));
        TextView badge = text(state == Setup.State.DONE ? "Listo" : state == Setup.State.PENDING ? "Pendiente" : "Por confirmar",
            Theme.DETAIL, state == Setup.State.DONE ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY, true);
        badge.setBackground(Theme.round(this, state == Setup.State.DONE ? 0xe6ffffff : 0x26ffffff, Theme.PILL));
        badge.setPadding(dp(9), dp(2), dp(9), dp(2));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
        badgeParams.setMarginStart(dp(10));
        heading.addView(badge, badgeParams);
        words.addView(heading);
        addSpaced(words, text(detail, Theme.LABEL, Theme.TEXT_SECONDARY, false), 3);
        if (extra != null) addSpaced(words, extra, 4);
        LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1);
        wordsParams.setMarginStart(dp(14));
        wordsParams.setMarginEnd(dp(12));
        row.addView(words, wordsParams);
        if (action != null) {
            if (action instanceof TextView) {
                ((TextView) action).setGravity(Gravity.CENTER);
                ((TextView) action).setMinWidth(dp(190));
            } else if (action instanceof LinearLayout) {
                for (int i = 0; i < ((LinearLayout) action).getChildCount(); i++) {
                    View child = ((LinearLayout) action).getChildAt(i);
                    if (child instanceof TextView) {
                        ((TextView) child).setGravity(Gravity.CENTER);
                        ((TextView) child).setMinWidth(dp(190));
                    }
                }
            }
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-2, -2);
            actionParams.gravity = Gravity.CENTER_VERTICAL;
            row.addView(action, actionParams);
        }
        addSpaced(welcomeSteps, row, welcomeSteps.getChildCount() == 0 ? 4 : 6);
    }

    /** Círculo del paso: número mientras falta; blanco con visto cuando está listo; tenue si no se puede saber. */
    private static final class StepDot extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path check = new Path();
        private final int number;
        private final Setup.State state;

        StepDot(Context context, int number, Setup.State state) {
            super(context);
            this.number = number;
            this.state = state;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight()), stroke = size / 16f, r = size / 2f - stroke;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            if (state == Setup.State.DONE) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Theme.TEXT_PRIMARY);
                canvas.drawCircle(cx, cy, r + stroke / 2, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(stroke * 1.6f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(Theme.DARK_TEXT);
                check.reset();
                check.moveTo(cx - r * .42f, cy + r * .02f);
                check.lineTo(cx - r * .1f, cy + r * .34f);
                check.lineTo(cx + r * .45f, cy - r * .3f);
                canvas.drawPath(check, paint);
                return;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(state == Setup.State.PENDING ? 0xccffffff : 0x66ffffff);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(size * .48f);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            Paint.FontMetrics metrics = paint.getFontMetrics();
            canvas.drawText(String.valueOf(number), cx, cy - (metrics.ascent + metrics.descent) / 2, paint);
        }
    }

    private LinearLayout statusRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(12), dp(9), dp(12), dp(9));
        row.setBackground(Theme.round(this, Theme.GLASS_FILL, Theme.CARD));
        row.addView(text(label, Theme.BODY, Theme.TEXT_PRIMARY, true), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(text(value, Theme.BODY, Theme.TEXT_SECONDARY, false));
        addSpaced(parent, row, 8);
        return row;
    }

    /** Fila de estado que se puede elegir con el mando, el mouse o el teclado: blanca al enfocarse. */
    private void makeActionable(LinearLayout row, String description, Runnable action) {
        row.setFocusable(true);
        row.setClickable(true);
        row.setDefaultFocusHighlightEnabled(false);
        row.setContentDescription(description);
        row.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        row.setOnClickListener(view -> { Motion.press(row, 1.02f); action.run(); });
        row.setOnFocusChangeListener((view, focused) -> {
            row.setBackground(Theme.round(this, focused ? Theme.GLASS_FILL_FOCUSED : Theme.GLASS_FILL, Theme.CARD));
            for (int i = 0; i < row.getChildCount(); i++) {
                View child = row.getChildAt(i);
                if (child instanceof TextView) {
                    ((TextView) child).setTextColor(focused ? (i == 0 ? Theme.DARK_TEXT : 0xb3111111)
                        : (i == 0 ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY));
                }
            }
            row.animate().cancel();
            row.animate().scaleX(focused ? 1.02f : 1).scaleY(focused ? 1.02f : 1)
                .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING).withLayer();
        });
    }

    private void openRemote() {
        Intent leanback = getPackageManager().getLeanbackLaunchIntentForPackage(REMOTE);
        Intent intent = leanback != null ? leanback : getPackageManager().getLaunchIntentForPackage(REMOTE);
        LinearLayout panel = overlay.panel(680, false, null);
        heading(panel, "Mandos");
        LinearLayout row = new LinearLayout(this);
        View apple = remoteCard("Casa y Siri", "En Mandos activa Casa: el iPhone podrá encender, apagar y cambiar el volumen con Siri.");
        View google = remoteCard("iPhone y Android", "Instala la app Google TV, toca el botón de mando y elige Butake OS. Escribe el código que aparece en la TV.");
        row.addView(apple, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        params.setMarginStart(dp(12));
        row.addView(google, params);
        addSpaced(panel, row, 16);
        if (intent != null) {
            TextView setup = button("Configurar mando", () -> open(intent));
            addSpaced(panel, setup, 16);
            setup.requestFocus();
        } else {
            addSpaced(panel, text("La configuración de mandos no está disponible en esta instalación.",
                Theme.BODY, Theme.TEXT_SECONDARY, false), 16);
        }
    }

    private View remoteCard(String title, String message) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Theme.round(this, Theme.GLASS_FILL, Theme.CARD));
        card.addView(new Glyph(this, "remote"), new LinearLayout.LayoutParams(dp(32), dp(32)));
        addSpaced(card, text(title, Theme.ROW, Theme.TEXT_PRIMARY, true), 8);
        addSpaced(card, text(message, Theme.BODY, Theme.TEXT_SECONDARY, false), 8);
        return card;
    }

    private void notifyUser(CharSequence message) {
        if (message == null || message.length() == 0) return;
        home.removeCallbacks(hideNotice);
        if (notice != null) home.removeView(notice);
        notice = text(message, Theme.BODY, Theme.TEXT_PRIMARY, true);
        notice.setBackground(Theme.round(this, 0xe62a2d33, Theme.PILL));
        notice.setPadding(dp(24), dp(10), dp(24), dp(10));
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.topMargin = dp(Theme.SAFE_Y + 52);
        home.addView(notice, params);
        Motion.enter(notice, 240, 1, 0, -dp(20), Motion.SPRING);
        home.postDelayed(hideNotice, 2500);
    }

    private TextView button(String label, Runnable action) {
        TextView view = text(label, Theme.ROW, Theme.TEXT_PRIMARY, true);
        view.setContentDescription(label);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinHeight(dp(48));
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setFocusable(true);
        view.setClickable(true);
        view.setDefaultFocusHighlightEnabled(false);
        view.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        view.setOnClickListener(v -> {
            if (Motion.enabled()) {
                view.animate().cancel();
                view.setScaleX(.94f);
                view.setScaleY(.94f);
                float rest = view.hasFocus() ? 1.03f : 1;
                view.animate().scaleX(rest).scaleY(rest).setDuration(120).setInterpolator(Motion.SPRING);
            }
            action.run();
        });
        view.setOnFocusChangeListener((v, focused) -> styleButton(view, focused));
        styleButton(view, false);
        return view;
    }

    private void styleButton(TextView view, boolean focused) {
        view.setBackground(Theme.round(this, focused ? Theme.GLASS_FILL_FOCUSED : Theme.GLASS_FILL, Theme.CARD));
        view.setTextColor(focused ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
        view.animate().cancel();
        view.animate().scaleX(focused ? 1.03f : 1).scaleY(focused ? 1.03f : 1)
            .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING).withLayer();
    }

    private void heading(LinearLayout parent, String title) {
        TextView label = text(title, Theme.TITLE, Theme.TEXT_PRIMARY, true);
        label.setAccessibilityHeading(true);
        parent.addView(label);
    }

    private void open(Intent intent) {
        // Hay dos apps de ajustes (la de tablet y la de TV): las pantallas de ajustes van directo a las de TV
        // cuando las tienen, para que Android no pregunte cuál usar.
        String action = intent.getAction();
        if (action != null && action.startsWith("android.settings.") && intent.getPackage() == null
                && intent.getComponent() == null) {
            Intent tv = new Intent(intent).setPackage("com.android.tv.settings");
            if (tv.resolveActivity(getPackageManager()) != null) intent = tv;
        }
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            notifyUser("Esta opción no está disponible.");
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void addSpaced(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    private TextView text(CharSequence label, int size, int color, boolean medium) {
        return Theme.text(this, label, size, color, medium);
    }

    private int dp(int value) { return Theme.dp(this, value); }
    private void importBackground(android.net.Uri uri) {
        if (importingPhoto) return;
        importingPhoto = true;
        String owner = profiles.current();
        worker.execute(() -> {
            try {
                Bitmap image = decodeLimited(ImageDecoder.createSource(getContentResolver(), uri));
                saveBackground(image, null, owner, null);
                runOnUiThread(() -> {
                    importingPhoto = false;
                    if (isDestroyed() || !owner.equals(profiles.current())) return;
                    overlay.closeAll();
                    applyBackground(PHOTO);
                    showCropEditor(new Gallery(getFilesDir(), appearance, owner).current()); // desde archivos: encuadre de inmediato
                });
            } catch (IOException | RuntimeException invalid) {
                runOnUiThread(() -> { importingPhoto = false; notifyUser("No se pudo abrir esa imagen."); });
            }
        });
    }

    /** Foto decodificada a no más de 3000 px de lado (suficiente para encuadrar una TV 4K sin gastar memoria). */
    private static Bitmap decodeLimited(ImageDecoder.Source source) throws IOException {
        return ImageDecoder.decodeBitmap(source, (decoder, info, unused) -> {
            int width = info.getSize().getWidth(), height = info.getSize().getHeight();
            double scale = Math.min(1.0, 3000.0 / Math.max(width, height));
            decoder.setTargetSize(Math.max(1, (int) (width * scale)), Math.max(1, (int) (height * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    /**
     * Guarda una foto en la galería del perfil y la deja de fondo: la completa (para volver a encuadrar) y el recorte
     * 16:9 de hasta 2560×1440. photoId null = foto nueva; si no, se vuelve a encuadrar esa. fraction null = centrado.
     */
    private String saveBackground(Bitmap full, RectF fraction, String owner, String photoId) throws IOException {
        Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
        String id = photoId == null ? Gallery.newId() : photoId;
        if (photoId == null) {
            File original = gallery.newOriginal(id);
            File temp = new File(original.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                if (!full.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw new IOException("JPEG");
            }
            if (!temp.renameTo(original)) throw new IOException("rename");
        }
        RectF frame = frameFor(full, fraction);
        int px = Math.round(frame.left * full.getWidth()), py = Math.round(frame.top * full.getHeight());
        int pw = Math.max(1, Math.min(full.getWidth() - px, Math.round(frame.width() * full.getWidth())));
        int ph = Math.max(1, Math.min(full.getHeight() - py, Math.round(frame.height() * full.getHeight())));
        Bitmap crop = Bitmap.createBitmap(full, px, py, pw, ph);
        float k = Math.min(1f, 2560f / pw);
        if (k < 1f) crop = Bitmap.createScaledBitmap(crop, Math.round(pw * k), Math.round(ph * k), true);
        java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
        if (!crop.compress(Bitmap.CompressFormat.JPEG, 90, jpeg)) throw new IOException("JPEG");
        byte[] bytes = jpeg.toByteArray();
        try (FileOutputStream out = new FileOutputStream(gallery.crop(id))) { out.write(bytes); }
        writeCurrent(owner, bytes);
        gallery.put(id, frame);
        appearance.edit().putString("perfil." + owner + ".background", PHOTO).apply();
        return id;
    }

    /** El fondo en uso del perfil (lo que lee applyBackground). */
    private void writeCurrent(String owner, byte[] bytes) throws IOException {
        AtomicFile target = Profiles.backgroundFile(getFilesDir(), owner);
        FileOutputStream output = target.startWrite();
        try {
            output.write(bytes);
            target.finishWrite(output);
        } catch (IOException | RuntimeException failed) {
            target.failWrite(output);
            throw failed;
        }
    }

    /** Pone de fondo una foto de la galería (desde el panel o la rotación). */
    private void usePhoto(String owner, String id, boolean announce) {
        worker.execute(() -> {
            Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(gallery.crop(id).toPath());
                writeCurrent(owner, bytes);
                gallery.use(id);
                appearance.edit().putString("perfil." + owner + ".background", PHOTO).apply();
                runOnUiThread(() -> {
                    if (isDestroyed() || !owner.equals(profiles.current())) return;
                    applyBackground(PHOTO);
                    if (announce) notifyUser("Fondo cambiado");
                });
            } catch (IOException | RuntimeException missing) {
                runOnUiThread(() -> notifyUser("No se pudo abrir esa foto."));
            }
        });
    }

    /**
     * Una vez por equipo: el salvapantallas de Butake (fotos de la galería y la hora) aparece a los 15 minutos sin uso,
     * y la TV se apaga recién a las 4 horas (como Google TV). Después se respeta lo que se cambie en Ajustes.
     */
    private void configureScreensaver() {
        if (appearance.getBoolean("salvapantallas_configurado", false)) return;
        if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        try {
            android.content.ContentResolver resolver = getContentResolver();
            String dream = new android.content.ComponentName(this, Salvapantallas.class).flattenToString();
            Settings.Secure.putString(resolver, "screensaver_components", dream);
            Settings.Secure.putInt(resolver, "screensaver_enabled", 1);
            Settings.Secure.putInt(resolver, "screensaver_activate_on_sleep", 1);
            Settings.Secure.putInt(resolver, "screensaver_activate_on_dock", 0);
            // En Android TV, screen_off_timeout es "salvapantallas después de" y sleep_timeout, "apagar después de".
            Settings.System.putInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, 15 * 60 * 1000);
            Settings.Secure.putInt(resolver, "sleep_timeout", 4 * 60 * 60 * 1000);
            // La base trae "mantener encendida mientras carga": con eso la TV nunca queda inactiva (ni salvapantallas
            // ni apagado). Un PC enchufado siempre "carga".
            Settings.Global.putInt(resolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0);
            appearance.edit().putBoolean("salvapantallas_configurado", true).apply();
        } catch (RuntimeException denied) { /* Sin permiso: queda lo de Android. */ }
    }

    private boolean updateAnnounced;

    /** Actualizaciones: avisa si una versión no arrancó o si hay una lista, y revisa una vez al día. */
    private void checkUpdates() {
        if (updater == null || isDestroyed()) return;
        String failed = updater.takeFailure();
        if (failed != null) notifyUser("La actualización no arrancó bien: Butake OS volvió a la versión anterior.");
        String ready = updater.prepared();
        if (!ready.isEmpty() && !updateAnnounced) {
            updateAnnounced = true;
            notifyUser("Hay una actualización de Butake OS lista. Reinicia desde el Centro de control.");
        }
        if (updater.due()) updater.check(() -> runOnUiThread(() -> {
            if (!updater.prepared().isEmpty() || updater.downloaded()) home.postDelayed(this::checkUpdates, 30_000);
        }));
    }

    /** Estado de las actualizaciones en una línea (Sistema y Centro de control). */
    private String updateStatus() {
        if (updater == null) return "";
        if (!updater.prepared().isEmpty()) return "Versión " + updater.prepared() + " lista: se instala al reiniciar";
        if (updater.downloaded()) return "Preparando la versión " + updater.available() + "…";
        if (updater.running()) return updater.progress >= 0
            ? "Descargando la versión " + updater.available() + ": " + updater.progress + " %" : "Buscando actualizaciones…";
        if (updater.url().isEmpty()) return "Sin servidor de actualizaciones configurado";
        if (!updater.error.isEmpty()) return "No se pudo revisar: " + updater.error;
        long last = updater.lastCheck();
        return last == 0 ? "Aún no se ha revisado" : "Al día · revisado " + android.text.format.DateUtils
            .getRelativeTimeSpanString(last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS);
    }

    /** Pide a butake-ota cambiar la pantalla principal; el equipo se reinicia en unos segundos. */
    private void changeScreen(boolean toTv) {
        File dir = new File(getFilesDir(), "ota");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "pantalla"))) {
            out.write((toTv ? "tv" : "panel").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            dir.setExecutable(true, false);
            notifyUser(toTv ? "Cambiando a la TV: el equipo se reinicia en unos segundos (necesita la TV conectada)."
                : "Cambiando a la pantalla del notebook: el equipo se reinicia en unos segundos.");
        } catch (IOException failed) {
            notifyUser("No se pudo cambiar de pantalla.");
        }
    }

    private void restartForUpdate() {
        try {
            updater.restart();
            notifyUser("Reiniciando para instalar la actualización…");
        } catch (IOException failed) {
            notifyUser("No se pudo pedir el reinicio.");
        }
    }

    /** Fondos de antes de la galería: la foto suelta del perfil pasa a ser la primera de su galería. */
    private void migrateGallery(String owner) {
        Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
        if (!gallery.ids().isEmpty()) return;
        File legacyOriginal = Profiles.originalFile(getFilesDir(), owner);
        File legacyCrop = Profiles.backgroundFile(getFilesDir(), owner).getBaseFile();
        if (!legacyOriginal.isFile() && !legacyCrop.isFile()) return;
        try {
            String id = Gallery.newId();
            File source = legacyOriginal.isFile() ? legacyOriginal : legacyCrop;
            java.nio.file.Files.copy(source.toPath(), gallery.newOriginal(id).toPath());
            java.nio.file.Files.copy(legacyCrop.isFile() ? legacyCrop.toPath() : source.toPath(), gallery.crop(id).toPath());
            RectF frame = legacyOriginal.isFile() ? savedFrame() : null;
            gallery.put(id, frame == null ? new RectF(0, 0, 1, 1) : frame);
            legacyOriginal.delete();
        } catch (IOException | RuntimeException ignored) { /* Se queda como estaba. */ }
    }

    /** Rotación: si el fondo es de la galería y pasó el intervalo, se pone la siguiente foto. */
    private final Runnable rotateTick = new Runnable() {
        @Override public void run() {
            home.removeCallbacks(this);
            String owner = profiles.current();
            Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
            long every = Gallery.interval(gallery.rotation());
            if (every > 0 && PHOTO.equals(appearance.getString(profiles.key("background"), ORIGINAL))
                    && !overlay.open() && System.currentTimeMillis() - gallery.rotatedAt() >= every) {
                String next = gallery.next();
                if (next != null) usePhoto(owner, next, false);
            }
            home.postDelayed(this, 60_000);
        }
    };

    /** Marco 16:9 en fracciones de la foto: el pedido (corregido a 16:9 y dentro) o el centrado más grande. */
    private static RectF frameFor(Bitmap full, RectF fraction) {
        float w = full.getWidth(), h = full.getHeight();
        float frameW = Math.min(w, h * 16f / 9f), frameH = frameW * 9f / 16f;
        float left = (w - frameW) / 2f, top = (h - frameH) / 2f;
        if (fraction != null && fraction.width() > 0 && fraction.height() > 0) {
            frameW = Math.min(frameW, Math.max(w * .1f, fraction.width() * w));
            frameH = frameW * 9f / 16f;
            float cx = fraction.centerX() * w, cy = fraction.centerY() * h;
            left = Math.max(0, Math.min(w - frameW, cx - frameW / 2f));
            top = Math.max(0, Math.min(h - frameH, cy - frameH / 2f));
        }
        return new RectF(left / w, top / h, (left + frameW) / w, (top + frameH) / h);
    }

    private RectF savedFrame() {
        String raw = appearance.getString(profiles.key("background_crop"), "");
        String[] parts = raw.split(",");
        if (parts.length != 4) return null;
        try {
            return new RectF(Float.parseFloat(parts[0]), Float.parseFloat(parts[1]),
                Float.parseFloat(parts[2]), Float.parseFloat(parts[3]));
        } catch (NumberFormatException bad) {
            return null;
        }
    }

    private PhotoServer photoServer;
    private Updater updater;

    /** Dirección IPv4 de la TV en la red de casa (Ethernet o Wi-Fi), o null sin red. */
    private String localAddress() {
        android.net.ConnectivityManager manager = getSystemService(android.net.ConnectivityManager.class);
        android.net.Network network = manager == null ? null : manager.getActiveNetwork();
        android.net.LinkProperties link = network == null ? null : manager.getLinkProperties(network);
        if (link == null) return null;
        for (android.net.LinkAddress address : link.getLinkAddresses()) {
            if (address.getAddress() instanceof java.net.Inet4Address && !address.getAddress().isLoopbackAddress()) {
                return address.getAddress().getHostAddress();
            }
        }
        return null;
    }

    private String readAsset(String name) {
        try (java.io.InputStream in = getAssets().open(name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int read; (read = in.read(buffer)) > 0; ) out.write(buffer, 0, read);
            return out.toString("UTF-8");
        } catch (IOException missing) {
            return "";
        }
    }

    /**
     * Foto propia: QR para subirla desde el teléfono (la TV sirve una página en la red de casa mientras este panel
     * está abierto), encuadre con el mando y, como alternativa, los archivos de la TV.
     */
    private void showPhotoSource() {
        String owner = profiles.current();
        LinearLayout panel = overlay.panel(900, false, () -> {
            if (photoServer != null) { photoServer.stop(); photoServer = null; }
        });
        heading(panel, "Foto propia");
        LinearLayout body = new LinearLayout(this);
        body.setGravity(Gravity.CENTER_VERTICAL);
        String address = localAddress();
        photoServer = address == null ? null : new PhotoServer(getCacheDir(), readAsset("fondo.html"),
            (file, x, y, w, h) -> {
                try {
                    Bitmap image = decodeLimited(ImageDecoder.createSource(file));
                    saveBackground(image, new RectF(x, y, x + w, y + h), owner, null);
                    file.delete();
                    runOnUiThread(() -> {
                        if (isDestroyed() || !owner.equals(profiles.current())) return;
                        applyBackground(PHOTO);
                        notifyUser("Fondo nuevo desde el teléfono");
                    });
                } catch (IOException | RuntimeException invalid) {
                    runOnUiThread(() -> notifyUser("La foto llegó, pero no se pudo abrir."));
                }
            });
        boolean serving = photoServer != null && photoServer.start();
        LinearLayout steps = column();
        if (serving) {
            String url = "http://" + address + ":" + photoServer.port + "/f/" + photoServer.token;
            body.addView(qrCard(url, "Desde el teléfono", "iPhone o Android, sin instalar nada"),
                new LinearLayout.LayoutParams(dp(300), -2));
            steps.addView(text("1. Escanea el código con la cámara del teléfono (conectado a la misma red de la TV).",
                Theme.BODY, Theme.TEXT_PRIMARY, false));
            addSpaced(steps, text("2. Elige una foto y encuádrala con los dedos dentro del marco de la TV.",
                Theme.BODY, Theme.TEXT_PRIMARY, false), 10);
            addSpaced(steps, text("3. Toca «Poner en la TV». El fondo cambia al instante.",
                Theme.BODY, Theme.TEXT_PRIMARY, false), 10);
            addSpaced(steps, text("La página funciona solo mientras este panel está abierto.",
                Theme.LABEL, Theme.TEXT_TERTIARY, false), 12);
        } else {
            photoServer = null;
            steps.addView(text("Para subir una foto desde el teléfono, la TV necesita estar conectada a la red de casa.",
                Theme.BODY, Theme.TEXT_SECONDARY, false));
        }
        LinearLayout.LayoutParams stepsParams = new LinearLayout.LayoutParams(0, -2, 1);
        if (serving) stepsParams.setMarginStart(dp(24));
        body.addView(steps, stepsParams);
        addSpaced(panel, body, 14);
        LinearLayout actions = new LinearLayout(this);
        String inUse = new Gallery(getFilesDir(), appearance, owner).current();
        TextView frame = !inUse.isEmpty() && PHOTO.equals(appearance.getString(profiles.key("background"), ORIGINAL))
            ? button("Encuadrar la foto en uso", () -> { overlay.pop(); showCropEditor(inUse); }) : null;
        TextView files = button("Elegir de los archivos de la TV", () -> {
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK_BACKGROUND);
            } catch (ActivityNotFoundException unavailable) { notifyUser("El selector de archivos no está disponible."); }
        });
        if (frame != null) {
            frame.setGravity(Gravity.CENTER);
            actions.addView(frame, new LinearLayout.LayoutParams(0, -2, 1));
        }
        files.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams filesParams = new LinearLayout.LayoutParams(0, -2, 1);
        if (frame != null) filesParams.setMarginStart(dp(12));
        actions.addView(files, filesParams);
        addSpaced(panel, actions, 18);
        (frame != null ? frame : files).requestFocus();
    }

    /** Encuadre con el mando de una foto de la galería del perfil. */
    private void showCropEditor(String id) {
        String owner = profiles.current();
        Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
        File source = id == null || id.isEmpty() ? null : gallery.original(id);
        if (source == null || !source.isFile()) { notifyUser("Primero elige una foto."); return; }
        Bitmap photo;
        try { photo = decodeLimited(ImageDecoder.createSource(source)); }
        catch (IOException invalid) { notifyUser("No se pudo abrir la foto."); return; }
        LinearLayout panel = overlay.panel(1000, false, null);
        heading(panel, "Encuadrar el fondo");
        addSpaced(panel, text("Flechas: mover el marco. Lo que queda dentro es lo que se ve en la TV.",
            Theme.LABEL, Theme.TEXT_SECONDARY, false), 4);
        CropView crop = new CropView(this, photo, gallery.frame(id));
        LinearLayout.LayoutParams cropParams = new LinearLayout.LayoutParams(-1, Math.min(dp(380), home.getHeight() - dp(260)));
        cropParams.topMargin = dp(12);
        panel.addView(crop, cropParams);
        LinearLayout actions = new LinearLayout(this);
        TextView closer = button("Acercar", () -> crop.zoom(.85f));
        TextView farther = button("Alejar", () -> crop.zoom(1 / .85f));
        TextView save = button("Guardar", () -> {
            RectF chosen = crop.fraction();
            worker.execute(() -> {
                try {
                    saveBackground(photo, chosen, owner, id);
                    runOnUiThread(() -> {
                        overlay.closeAll();
                        applyBackground(PHOTO);
                        notifyUser("Fondo encuadrado");
                    });
                } catch (IOException | RuntimeException failed) {
                    runOnUiThread(() -> notifyUser("No se pudo guardar el fondo."));
                }
            });
        });
        for (TextView action : new TextView[]{closer, farther, save}) {
            action.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            if (actions.getChildCount() > 0) params.setMarginStart(dp(12));
            actions.addView(action, params);
        }
        addSpaced(panel, actions, 14);
        crop.requestFocus();
    }

    /** Guía abierta durante la espera de Google: se actualiza la cuenta regresiva. */
    private final Runnable refreshWelcome = () -> { if (welcomeSteps != null) renderWelcome(false); };
    private TextView waitClock, waitButton;
    private WaitBar waitBar;

    /** Barra de avance de la espera: pista tenue y relleno blanco redondeado. */
    private static final class WaitBar extends View {
        float progress;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        WaitBar(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float h = getHeight(), r = h / 2f, w = getWidth();
            paint.setColor(0x33ffffff);
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            paint.setColor(0xe6ffffff);
            float fill = Math.max(h, w * Math.max(0f, Math.min(1f, progress)));
            canvas.drawRoundRect(0, 0, fill, h, r, r, paint);
        }
    }
    /** Reloj de la espera: cada segundo; al llegar a cero se redibuja la guía y aparece "Agregar cuenta". */
    private final Runnable tickWelcome = new Runnable() {
        @Override public void run() {
            if (welcomeSteps == null || waitClock == null) return;
            long left = Setup.waitLeft(Inicio.this);
            if (left <= 0) { renderWelcome(true); return; }
            waitClock.setText(clock(left));
            waitClock.setContentDescription("Faltan " + minutes(left) + " para iniciar sesión");
            if (waitBar != null) { waitBar.progress = 1f - (float) left / Setup.ESPERA_MS; waitBar.invalidate(); }
            if (waitButton != null) waitButton.setText("Disponible en " + minutes(left));
            home.postDelayed(this, 1000);
        }
    };

    private static String clock(long ms) {
        long s = (ms + 999) / 1000;
        return String.format(java.util.Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }

    /** Botón que todavía no se puede usar: atenuado y sin foco. */
    private TextView disabledButton(String label) {
        TextView view = text(label, Theme.ROW, Theme.TEXT_SECONDARY, true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(48));
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setFocusable(false);
        view.setAlpha(.55f);
        view.setBackground(Theme.round(this, 0x1affffff, Theme.PILL));
        return view;
    }

    private static String minutes(long ms) {
        long m = Math.max(1, (ms + 59_999) / 60_000);
        return m == 1 ? "1 minuto" : m + " minutos";
    }

    private void openPlayStore() {
        // Sin cuenta, Google Play solo muestra errores: primero se completa la guía (registro, espera y cuenta).
        if (Setup.account(this) != Setup.State.DONE) {
            notifyUser("Primero completa la guía: registro del equipo, espera y cuenta de Google.");
            showWelcome();
            return;
        }
        Intent intent = getPackageManager().getLeanbackLaunchIntentForPackage(PLAY_STORE);
        if (intent == null) {
            intent = getPackageManager().getLaunchIntentForPackage(PLAY_STORE);
        }
        if (intent == null) {
            notifyUser("Google Play no está disponible en esta imagen.");
        } else {
            open(intent);
        }
    }

    private Map<String, String> readStatus() {
        Map<String, String> map = new LinkedHashMap<>();
        File file = new File(STATUS_PATH);
        if (!file.canRead()) return map;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int idx = line.indexOf('=');
                if (idx > 0) {
                    map.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
                }
            }
        } catch (Exception ignored) {}
        return map;
    }

    private void chooseApk() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{APK_TYPE, "application/octet-stream"});
        try {
            startActivityForResult(picker, PICK_APK);
        } catch (ActivityNotFoundException unavailable) {
            notifyUser("El selector de archivos no está disponible.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == PICK_BACKGROUND) {
            importBackground(data.getData());
            return;
        }
        if (request != PICK_APK) return;
        String type = getContentResolver().getType(data.getData());
        if (type != null && !APK_TYPE.equals(type) && !"application/octet-stream".equals(type)) {
            notifyUser("Selecciona un archivo APK.");
            return;
        }
        open(new Intent(Intent.ACTION_VIEW).setDataAndType(data.getData(), APK_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

}
