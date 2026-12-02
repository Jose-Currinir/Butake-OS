package cl.butake.tv.inicio;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Apps {
    static final class Entry {
        final String pkg, title;
        final Intent launch;
        final Drawable icon, banner;
        final boolean television;

        Entry(String pkg, String title, Intent launch, Drawable icon, Drawable banner, boolean television) {
            this.pkg = pkg;
            this.title = title;
            this.launch = launch;
            this.icon = icon;
            this.banner = banner;
            this.television = television;
        }
    }

    static List<Entry> load(PackageManager pm, String ownPackage) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            boolean tv = Intent.CATEGORY_LEANBACK_LAUNCHER.equals(category);
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                String pkg = info.activityInfo.packageName;
                if (pkg.equals(ownPackage) || entries.containsKey(pkg) || !info.activityInfo.exported
                        || !info.activityInfo.enabled || !info.activityInfo.applicationInfo.enabled) continue;
                Intent launch = tv ? new Intent(query).setClassName(pkg, info.activityInfo.name)
                    : pm.getLaunchIntentForPackage(pkg);
                if (launch == null) continue;
                Drawable banner = tv ? info.activityInfo.loadBanner(pm) : null;
                if (tv && banner == null) banner = info.activityInfo.applicationInfo.loadBanner(pm);
                entries.put(pkg, new Entry(pkg, info.loadLabel(pm).toString(),
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), info.loadIcon(pm), banner, tv));
            }
        }
        List<Entry> result = new ArrayList<>(entries.values());
        result.sort(Comparator.comparing((Entry entry) -> !entry.television)
            .thenComparing(entry -> entry.title, String.CASE_INSENSITIVE_ORDER));
        return result;
    }
}
