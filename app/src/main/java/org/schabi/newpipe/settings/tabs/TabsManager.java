package org.schabi.newpipe.settings.tabs;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import androidx.preference.PreferenceManager;

import org.schabi.newpipe.R;

import java.util.ArrayList;
import java.util.List;

public final class TabsManager {
    private static final String VITA_ORDER_KEY = "vita_tabs_order_v2";

    private final SharedPreferences sharedPreferences;
    private final String savedTabsKey;
    private final Context context;
    private SavedTabsChangeListener savedTabsChangeListener;
    private SharedPreferences.OnSharedPreferenceChangeListener preferenceChangeListener;

    private TabsManager(final Context context) {
        this.context = context;
        this.sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        this.savedTabsKey = context.getString(R.string.saved_tabs_key);
    }

    public static TabsManager getManager(final Context context) {
        return new TabsManager(context);
    }

    public List<Tab> getTabs() {
        final String savedJson = sharedPreferences.getString(savedTabsKey, null);
        try {
            final List<Tab> tabs = new ArrayList<>(TabsJsonHelper.getTabsFromJson(savedJson));
            // One-time VitaTube order: Suggested, Feed, Subs, Live, Playlists; any other tabs
            // keep their relative order after those.
            if (!sharedPreferences.getBoolean(VITA_ORDER_KEY, false)) {
                sharedPreferences.edit().putBoolean(VITA_ORDER_KEY, true).apply();
                final int[] order = {Tab.SuggestedTab.ID, Tab.FeedTab.ID,
                        Tab.SubscriptionsTab.ID, Tab.DefaultKioskTab.ID, Tab.BookmarksTab.ID};
                final List<Tab> sorted = new ArrayList<>();
                for (final int id : order) {
                    for (final Tab tab : tabs) {
                        if (tab.getTabId() == id && !sorted.contains(tab)) {
                            sorted.add(tab);
                        }
                    }
                }
                for (final Tab tab : tabs) {
                    if (!sorted.contains(tab)) {
                        sorted.add(tab);
                    }
                }
                saveTabs(sorted);
                return sorted;
            }
            return tabs;
        } catch (final TabsJsonHelper.InvalidJsonException e) {
            Toast.makeText(context, R.string.saved_tabs_invalid_json, Toast.LENGTH_SHORT).show();
            return getDefaultTabs();
        }
    }

    public void saveTabs(final List<Tab> tabList) {
        final String jsonToSave = TabsJsonHelper.getJsonToSave(tabList);
        sharedPreferences.edit().putString(savedTabsKey, jsonToSave).apply();
    }

    public void resetTabs() {
        sharedPreferences.edit().remove(savedTabsKey).apply();
    }

    public List<Tab> getDefaultTabs() {
        return TabsJsonHelper.getDefaultTabs();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Listener
    //////////////////////////////////////////////////////////////////////////*/

    public void setSavedTabsListener(final SavedTabsChangeListener listener) {
        if (preferenceChangeListener != null) {
            sharedPreferences.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener);
        }
        savedTabsChangeListener = listener;
        preferenceChangeListener = getPreferenceChangeListener();
        sharedPreferences.registerOnSharedPreferenceChangeListener(preferenceChangeListener);
    }

    public void unsetSavedTabsListener() {
        if (preferenceChangeListener != null) {
            sharedPreferences.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener);
        }
        preferenceChangeListener = null;
        savedTabsChangeListener = null;
    }

    private SharedPreferences.OnSharedPreferenceChangeListener getPreferenceChangeListener() {
        return (sp, key) -> {
            if (savedTabsKey.equals(key) && savedTabsChangeListener != null) {
                savedTabsChangeListener.onTabsChanged();
            }
        };
    }

    public interface SavedTabsChangeListener {
        void onTabsChanged();
    }
}
