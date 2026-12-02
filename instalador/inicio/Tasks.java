package cl.butake.tv.inicio;

import android.app.ActivityManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Tasks {
    final ActivityManager manager;
    private final Context context;
    private final SharedPreferences prefs;
    private final Map<String, Long> dismissed = new LinkedHashMap<>();
    /** De dónde salió la última lista: tareas del sistema, historial de uso o solo el historial del lanzador. */
    enum Source { TASKS, USAGE, HISTORY }
    Source source = Source.TASKS;
    boolean limited;

    Tasks(Context context, SharedPreferences prefs) {
        this.context = context;
        this.prefs = prefs;
        manager = context.getSystemService(ActivityManager.class);
        loadDismissed();
    }

    /** Relee las apps cerradas: la barra del mouse (otro componente) puede haberlas reabierto. */
    private void loadDismissed() {
        dismissed.clear();
        long now = System.currentTimeMillis();
        SharedPreferences.Editor editor = null;
        for (Map.Entry<String, ?> item : prefs.getAll().entrySet()) {
            if (!item.getKey().startsWith("closed.") || !(item.getValue() instanceof Long)) continue;
            long time = (Long) item.getValue();
            // Una marca "en el futuro" viene de un reloj que se corrigió: no puede esconder una app para siempre.
            if (time > now + 60000L) {
                if (editor == null) editor = prefs.edit();
                editor.remove(item.getKey());
                continue;
            }
            dismissed.put(item.getKey().substring(7), time);
        }
        if (editor != null) editor.apply();
    }

    void record(String pkg) {
        record(prefs, pkg);
        dismissed.remove(pkg);
    }

    private static void record(SharedPreferences prefs, String pkg) {
        List<String> saved = new ArrayList<>(Arrays.asList(prefs.getString("recent", "").split(",")));
        saved.remove(pkg);
        saved.remove("");
        saved.add(0, pkg);
        prefs.edit().remove("closed." + pkg)
            .putString("recent", String.join(",", saved.subList(0, Math.min(12, saved.size())))).apply();
    }

    /**
     * Una app llegó al frente por cualquier camino (lo avisa la barra del mouse, que ve los cambios de ventana).
     * Sirve de historial propio cuando no hay permiso de tareas ni de uso, y vuelve a mostrar una app cerrada.
     */
    static void seen(Context context, String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(context.getPackageName())) return;
        PackageManager pm = context.getPackageManager();
        try {
            if (pm.getLeanbackLaunchIntentForPackage(pkg) == null && pm.getLaunchIntentForPackage(pkg) == null) return;
        } catch (RuntimeException unavailable) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        String recent = prefs.getString("recent", "");
        if (recent.startsWith(pkg + ",") || recent.equals(pkg)) {
            if (prefs.contains("closed." + pkg)) prefs.edit().remove("closed." + pkg).apply();
            return;
        }
        record(prefs, pkg);
    }

    Map<String, Integer> recent() {
        Map<String, Integer> found = new LinkedHashMap<>();
        limited = false;
        source = Source.TASKS;
        loadDismissed();
        if (context.checkSelfPermission("android.permission.REAL_GET_TASKS") == PackageManager.PERMISSION_GRANTED) {
            try {
                for (ActivityManager.RecentTaskInfo task : manager.getRecentTasks(20, ActivityManager.RECENT_IGNORE_UNAVAILABLE)) {
                    android.content.ComponentName component = task.baseIntent.getComponent();
                    if (component != null) found.putIfAbsent(component.getPackageName(), task.taskId);
                }
                reopenUsedSinceDismissal();
                found.keySet().removeAll(dismissed.keySet());
                return found;
            } catch (SecurityException unavailable) { /* Fall back to usage history. */ }
        }
        try {
            long now = System.currentTimeMillis();
            UsageEvents events = context.getSystemService(UsageStatsManager.class).queryEvents(now - 43200000L, now);
            Map<String, Long> last = new LinkedHashMap<>();
            UsageEvents.Event event = new UsageEvents.Event();
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED
                        && event.getTimeStamp() > dismissed.getOrDefault(event.getPackageName(), 0L)) {
                    last.put(event.getPackageName(), event.getTimeStamp());
                }
            }
            if (!last.isEmpty() || usageGranted()) {
                source = Source.USAGE;
                last.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .forEach(entry -> found.put(entry.getKey(), -1));
                // Lo que se abrió fuera del historial de uso (por ejemplo, antes de conceder el acceso).
                for (String pkg : prefs.getString("recent", "").split(",")) {
                    if (!pkg.isEmpty() && !dismissed.containsKey(pkg)) found.putIfAbsent(pkg, -1);
                }
                return found;
            }
        } catch (SecurityException unavailable) { /* Use launcher history. */ }
        limited = true;
        source = Source.HISTORY;
        for (String pkg : prefs.getString("recent", "").split(",")) {
            if (!pkg.isEmpty() && !dismissed.containsKey(pkg)) found.put(pkg, -1);
        }
        return found;
    }

    /** ¿Hay acceso de uso? (permiso privilegiado o "Acceso de uso" activado en Ajustes). */
    boolean usageGranted() {
        try {
            android.app.AppOpsManager ops = context.getSystemService(android.app.AppOpsManager.class);
            int mode = ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), context.getPackageName());
            if (mode == android.app.AppOpsManager.MODE_DEFAULT) {
                return context.checkSelfPermission("android.permission.PACKAGE_USAGE_STATS") == PackageManager.PERMISSION_GRANTED;
            }
            return mode == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** Una app cerrada en el selector vuelve a aparecer si se abrió de nuevo por cualquier camino. */
    private void reopenUsedSinceDismissal() {
        if (dismissed.isEmpty()) return;
        long since = Long.MAX_VALUE;
        for (long time : dismissed.values()) since = Math.min(since, time);
        try {
            UsageEvents events = context.getSystemService(UsageStatsManager.class)
                .queryEvents(since, System.currentTimeMillis());
            UsageEvents.Event event = new UsageEvents.Event();
            SharedPreferences.Editor editor = prefs.edit();
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event);
                Long closed = dismissed.get(event.getPackageName());
                if (closed != null && event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED
                        && event.getTimeStamp() > closed) {
                    dismissed.remove(event.getPackageName());
                    editor.remove("closed." + event.getPackageName());
                }
            }
            editor.apply();
        } catch (SecurityException unavailable) { /* Sin acceso de uso: se mantiene hasta abrirla desde Inicio. */ }
    }

    /** Tarea viva de la app, para traerla al frente en vez de relanzarla (requiere permiso privilegiado). */
    Integer liveTask(String pkg) {
        if (context.checkSelfPermission("android.permission.REAL_GET_TASKS") != PackageManager.PERMISSION_GRANTED) return null;
        try {
            for (ActivityManager.RecentTaskInfo task : manager.getRecentTasks(20, ActivityManager.RECENT_IGNORE_UNAVAILABLE)) {
                android.content.ComponentName top = task.topActivity != null ? task.topActivity : task.baseIntent.getComponent();
                if (task.isRunning && top != null && pkg.equals(top.getPackageName())) return task.taskId;
            }
        } catch (SecurityException unavailable) { /* Sin permiso: se usa el intent normal. */ }
        return null;
    }

    void dismiss(String pkg) {
        long now = System.currentTimeMillis();
        dismissed.put(pkg, now);
        List<String> saved = new ArrayList<>(Arrays.asList(prefs.getString("recent", "").split(",")));
        saved.remove(pkg);
        prefs.edit().putLong("closed." + pkg, now).putString("recent", String.join(",", saved)).apply();
        try { manager.killBackgroundProcesses(pkg); }
        catch (SecurityException unavailable) { /* Android restricts cross-package kills. */ }
    }
}
