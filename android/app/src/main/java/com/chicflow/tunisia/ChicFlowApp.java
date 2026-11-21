package com.chicflow.tunisia;

import android.app.Application;

import com.chicflow.tunisia.repository.BrandRepository;
import com.chicflow.tunisia.repository.BudgetRepository;
import com.chicflow.tunisia.repository.OutfitRepository;
import com.chicflow.tunisia.repository.PhotoRepository;
import com.chicflow.tunisia.repository.WardrobeRepository;
import com.chicflow.tunisia.repository.WeekRepository;
import com.chicflow.tunisia.reminders.ReminderScheduler;
import com.chicflow.tunisia.sync.SyncManager;

/** Runs once when the app process starts: prepares the database layer and the sync. */
public class ChicFlowApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        WardrobeRepository.init(this);
        OutfitRepository.init(this);
        WeekRepository.init(this);
        BudgetRepository.init(this);
        BrandRepository.init(this);
        PhotoRepository.init(this);               // must come before SyncManager (it syncs the photos)
        SyncManager.init(this);
        SyncManager.getInstance().startNetworkMonitoring();
        ReminderScheduler.schedule(this);          // an alarm does not survive an app update or a force stop: arm it again
    }
}
