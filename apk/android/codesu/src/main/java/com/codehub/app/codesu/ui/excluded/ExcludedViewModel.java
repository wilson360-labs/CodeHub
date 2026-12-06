package com.codehub.app.codesu.ui.excluded;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.model.AppInfo;
import com.codehub.app.codesu.model.PKGName;
import com.codehub.app.codesu.util.AppListHelper;

public class ExcludedViewModel extends ViewModel {

    private final MutableLiveData<List<AppInfo>> appsList;
    private final MutableLiveData<List<AppInfo>> excludedList;

    public ExcludedViewModel() {
        appsList = new MutableLiveData<>();
        excludedList = new MutableLiveData<>();
        appsList.setValue(new ArrayList<>());
    }

    public MutableLiveData<List<AppInfo>> getAppsList() {
        return appsList;
    }

    public MutableLiveData<List<AppInfo>> getExcludedList() {
        return excludedList;
    }

    public void refreshList() {
        App.executorService.execute(new Runnable() {
            @Override
            public void run() {
                List<AppInfo> apps = AppListHelper.getAppsList(App.context, false);
                apps.sort(AppInfo::compareTo);

                List<AppInfo> exApps = new ArrayList<>();
                List<PKGName> pkgs;
                try {
                    pkgs = App.getDatabase().excludedPkgDao().getAll();
                } catch (RuntimeException firstError) {
                    if (!App.recoverDatabase(firstError)) {
                        pkgs = new ArrayList<>();
                    } else {
                        try {
                            pkgs = App.getDatabase().excludedPkgDao().getAll();
                        } catch (RuntimeException secondError) {
                            pkgs = new ArrayList<>();
                        }
                    }
                }
                Map<String, AppInfo> appsListMap = new HashMap<>();
                for (AppInfo app : apps)
                    appsListMap.put(app.getPkgName(), app);
                for (int i = 0; i < pkgs.size(); i++) {
                    if (appsListMap.containsKey(pkgs.get(i).name)) {
                        exApps.add(appsListMap.get(pkgs.get(i).name));
                        apps.remove(appsListMap.get(pkgs.get(i).name));
                    }
                }
                exApps.sort(AppInfo::compareTo);

                App.handler.post(new Runnable() {
                    @Override
                    public void run() {
                        appsList.setValue(apps);
                        excludedList.setValue(exApps);
                    }
                });
            }
        });
    }

    public void clearList() {
        appsList.setValue(new ArrayList<>());
        excludedList.setValue(new ArrayList<>());
    }

    public void addExcluded(AppInfo appInfo) {
        App.executorService.execute(new Runnable() {
            @Override
            public void run() {
                PKGName newExcludedItem = new PKGName();
                newExcludedItem.name = appInfo.getPkgName();
                try {
                    App.getDatabase().excludedPkgDao().insert(newExcludedItem);
                } catch (RuntimeException firstError) {
                    if (App.recoverDatabase(firstError)) {
                        try {
                            App.getDatabase().excludedPkgDao().insert(newExcludedItem);
                        } catch (RuntimeException ignored) {
                        }
                    }
                }
            }
        });
    }

    public void removeExcluded(AppInfo appInfo) {
        App.executorService.execute(new Runnable() {
            @Override
            public void run() {
                PKGName newExcludedItem = new PKGName();
                newExcludedItem.name = appInfo.getPkgName();
                try {
                    App.getDatabase().excludedPkgDao().delete(newExcludedItem);
                } catch (RuntimeException firstError) {
                    if (App.recoverDatabase(firstError)) {
                        try {
                            App.getDatabase().excludedPkgDao().delete(newExcludedItem);
                        } catch (RuntimeException ignored) {
                        }
                    }
                }
            }
        });
    }
}
