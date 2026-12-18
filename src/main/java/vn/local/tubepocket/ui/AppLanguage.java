package vn.local.tubepocket.ui;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.util.Locale;

import vn.local.tubepocket.R;

/** Changes this APK's interface locale only, independent of speech and account preferences. */
final class AppLanguage {
    private AppLanguage() {}

    @NonNull private static LocaleListCompat selection(int position) {
        return switch (position) {
            case 1 -> LocaleListCompat.forLanguageTags("en");
            case 2 -> LocaleListCompat.forLanguageTags("vi");
            default -> LocaleListCompat.getEmptyLocaleList();
        };
    }

    private static int checkedItem() {
        Locale locale = AppCompatDelegate.getApplicationLocales().get(0);
        if (locale == null) return 0;
        return switch (locale.getLanguage()) {
            case "en" -> 1;
            case "vi" -> 2;
            default -> 0;
        };
    }

    private static String[] names(AppCompatActivity activity) {
        return new String[] {
                activity.getString(R.string.tp_language_device),
                activity.getString(R.string.tp_language_english),
                activity.getString(R.string.tp_language_vietnamese)
        };
    }

    static String label(AppCompatActivity activity) {
        return activity.getString(R.string.tp_language_current, names(activity)[checkedItem()]);
    }

    static void showPicker(AppCompatActivity activity) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.tp_language)
                .setSingleChoiceItems(names(activity), checkedItem(), (dialog, position) -> {
                    dialog.dismiss();
                    LocaleListCompat next = selection(position);
                    if (!next.equals(AppCompatDelegate.getApplicationLocales())) {
                        AppCompatDelegate.setApplicationLocales(next);
                    }
                })
                .setNegativeButton(R.string.tp_cancel, null)
                .show();
    }
}
