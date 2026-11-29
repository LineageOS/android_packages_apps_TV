/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License
 */

package com.android.tv.common.recording;

import android.annotation.TargetApi;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.support.annotation.AnyThread;
import android.support.annotation.IntDef;
import android.support.annotation.NonNull;
import android.support.annotation.Nullable;
import android.support.annotation.WorkerThread;
import android.text.TextUtils;
import android.util.Log;

import com.android.tv.common.CommonPreferences;
import com.android.tv.common.SoftPreconditions;
import com.android.tv.common.dagger.annotations.ApplicationContext;
import com.android.tv.common.feature.CommonFeatures;

import java.io.File;
import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import javax.inject.Inject;
import javax.inject.Singleton;

/** Signals DVR storage status change such as plugging/unplugging. */
@TargetApi(Build.VERSION_CODES.N)
@Singleton
public class RecordingStorageStatusManager {
    private static final String TAG = "RecordingStorageStatusManager";

    /** Stable identifier for the primary external/shared storage volume. */
    public static final String STORAGE_ID_PRIMARY = "primary";

    /** Minimum storage size to support DVR. */
    public static final long MIN_STORAGE_SIZE_FOR_DVR_IN_BYTES = 4 * 1024 * 1024 * 1024L; // 4GB

    private static final long MIN_FREE_STORAGE_SIZE_FOR_DVR_IN_BYTES =
            1024 * 1024 * 1024L; // 1GB
    private static final String RECORDING_DATA_SUB_PATH = "/recording";

    /** Storage status constants. */
    @IntDef({
        STORAGE_STATUS_OK,
        STORAGE_STATUS_TOTAL_CAPACITY_TOO_SMALL,
        STORAGE_STATUS_FREE_SPACE_INSUFFICIENT,
        STORAGE_STATUS_MISSING
    })
    @Retention(RetentionPolicy.SOURCE)
    public @interface StorageStatus {}

    /** Current storage is OK to record a program. */
    public static final int STORAGE_STATUS_OK = 0;

    /** Current storage's total capacity is smaller than DVR requirement. */
    public static final int STORAGE_STATUS_TOTAL_CAPACITY_TOO_SMALL = 1;

    /** Current storage's free space is insufficient to record programs. */
    public static final int STORAGE_STATUS_FREE_SPACE_INSUFFICIENT = 2;

    /** Current storage is missing. */
    public static final int STORAGE_STATUS_MISSING = 3;

    /** Describes a mounted writable storage volume usable for DVR recordings. */
    public static final class StorageVolumeInfo {
        private final String mId;
        private final String mLabel;
        private final File mRootDir;
        private final long mTotalBytes;
        private final long mAvailableBytes;
        private final boolean mPrimary;
        private final boolean mRemovable;

        private StorageVolumeInfo(
                @NonNull String id,
                @NonNull String label,
                @NonNull File rootDir,
                long totalBytes,
                long availableBytes,
                boolean primary,
                boolean removable) {
            mId = id;
            mLabel = label;
            mRootDir = rootDir;
            mTotalBytes = totalBytes;
            mAvailableBytes = availableBytes;
            mPrimary = primary;
            mRemovable = removable;
        }

        @NonNull
        public String getId() {
            return mId;
        }

        @NonNull
        public String getLabel() {
            return mLabel;
        }

        @NonNull
        public File getRootDir() {
            return mRootDir;
        }

        public long getTotalBytes() {
            return mTotalBytes;
        }

        public long getAvailableBytes() {
            return mAvailableBytes;
        }

        public boolean isPrimary() {
            return mPrimary;
        }

        public boolean isRemovable() {
            return mRemovable;
        }

        public boolean meetsMinimumCapacity() {
            return mTotalBytes >= MIN_STORAGE_SIZE_FOR_DVR_IN_BYTES;
        }

        public boolean hasSufficientSpace() {
            return meetsMinimumCapacity()
                    && mAvailableBytes >= MIN_FREE_STORAGE_SIZE_FOR_DVR_IN_BYTES;
        }
    }

    private final Context mContext;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final Object mLock = new Object();
    private final Set<OnStorageMountChangedListener> mOnStorageMountChangedListeners =
            new CopyOnWriteArraySet<>();
    private final Set<OnStorageVolumesChangedListener> mOnStorageVolumesChangedListeners =
            new CopyOnWriteArraySet<>();
    private volatile MountedStorageStatus mMountedStorageStatus;
    private boolean mStorageValid;

    private static class MountedStorageStatus {
        private final boolean mStorageMounted;
        @Nullable private final File mStorageMountedDir;
        private final long mStorageMountedCapacity;
        @Nullable private final String mStorageVolumeId;

        private MountedStorageStatus(
                boolean mounted,
                @Nullable File mountedDir,
                long capacity,
                @Nullable String volumeId) {
            mStorageMounted = mounted;
            mStorageMountedDir = mountedDir;
            mStorageMountedCapacity = capacity;
            mStorageVolumeId = volumeId;
        }

        private boolean isValidForDvr() {
            return mStorageMounted && mStorageMountedCapacity >= MIN_STORAGE_SIZE_FOR_DVR_IN_BYTES;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof MountedStorageStatus)) {
                return false;
            }
            MountedStorageStatus status = (MountedStorageStatus) other;
            return mStorageMounted == status.mStorageMounted
                    && Objects.equals(mStorageMountedDir, status.mStorageMountedDir)
                    && mStorageMountedCapacity == status.mStorageMountedCapacity
                    && Objects.equals(mStorageVolumeId, status.mStorageVolumeId);
        }
    }

    public interface OnStorageMountChangedListener {

        /**
         * Listener for DVR storage status change.
         *
         * @param storageMounted {@code true} when DVR possible storage is mounted, {@code false}
         *     otherwise.
         */
        void onStorageMountChanged(boolean storageMounted);
    }

    /** Listener notified on the main thread when mounted volumes or storage selection change. */
    public interface OnStorageVolumesChangedListener {
        void onStorageVolumesChanged();
    }

    private final class StorageStatusBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStorageStatus(true);
        }
    }

    /**
     * Creates RecordingStorageStatusManager.
     *
     * @param context {@link Context}
     */
    @Inject
    public RecordingStorageStatusManager(@ApplicationContext Context context) {
        mContext = context;
        mMountedStorageStatus = getStorageStatusInternal();
        mStorageValid = mMountedStorageStatus.isValidForDvr();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_MEDIA_MOUNTED);
        filter.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        filter.addAction(Intent.ACTION_MEDIA_EJECT);
        filter.addAction(Intent.ACTION_MEDIA_REMOVED);
        filter.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        filter.addDataScheme(ContentResolver.SCHEME_FILE);
        mContext.registerReceiver(new StorageStatusBroadcastReceiver(), filter);
        CommonPreferences.addCommonPreferencesChangedListener(() -> refreshStorageStatus(true));
    }

    /**
     * Adds the listener for receiving storage status change.
     *
     * @param listener
     */
    public void addListener(OnStorageMountChangedListener listener) {
        mOnStorageMountChangedListeners.add(listener);
    }

    /** Removes the current listener. */
    public void removeListener(OnStorageMountChangedListener listener) {
        mOnStorageMountChangedListeners.remove(listener);
    }

    /** Adds a listener notified when mounted volumes or selected storage change. */
    public void addVolumesChangedListener(OnStorageVolumesChangedListener listener) {
        mOnStorageVolumesChangedListeners.add(listener);
    }

    /** Removes a previously added volumes changed listener. */
    public void removeVolumesChangedListener(OnStorageVolumesChangedListener listener) {
        mOnStorageVolumesChangedListeners.remove(listener);
    }

    /** Re-evaluates mounted storage volumes and the configured storage preference. */
    @AnyThread
    public void refreshStorageStatus() {
        refreshStorageStatus(false);
    }

    @AnyThread
    private void refreshStorageStatus(boolean notifyVolumesChanged) {
        MountedStorageStatus result = getStorageStatusInternal();
        boolean changed;
        boolean storageMounted = false;
        boolean validChanged = false;
        boolean valid = false;
        synchronized (mLock) {
            changed = !result.equals(mMountedStorageStatus);
            if (changed) {
                mMountedStorageStatus = result;
                storageMounted = result.mStorageMounted;
                valid = result.isValidForDvr();
                if (valid != mStorageValid) {
                    mStorageValid = valid;
                    validChanged = true;
                }
            }
        }
        if (!changed && !notifyVolumesChanged) {
            return;
        }
        final boolean notifyValidChanged = validChanged;
        final boolean notifyValid = valid;
        final boolean notifyCleanUp = changed && storageMounted;
        final boolean notifyVolumes = notifyVolumesChanged || changed;
        Runnable notifyRunnable =
                () -> {
                    if (notifyCleanUp) {
                        cleanUpDbIfNeeded();
                    }
                    if (notifyValidChanged) {
                        for (OnStorageMountChangedListener l : mOnStorageMountChangedListeners) {
                            l.onStorageMountChanged(notifyValid);
                        }
                    }
                    if (notifyVolumes) {
                        for (OnStorageVolumesChangedListener l :
                                mOnStorageVolumesChangedListeners) {
                            l.onStorageVolumesChanged();
                        }
                    }
                };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyRunnable.run();
        } else {
            mMainHandler.post(notifyRunnable);
        }
    }

    /** Returns true if a storage is mounted. */
    public boolean isStorageMounted() {
        return mMountedStorageStatus.mStorageMounted;
    }

    /** Returns all currently mounted writable storage volumes accessible to this app. */
    @AnyThread
    @NonNull
    public List<StorageVolumeInfo> getAvailableStorageVolumes() {
        List<StorageVolumeInfo> volumes = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        StorageManager storageManager = mContext.getSystemService(StorageManager.class);
        File[] externalFilesDirs = mContext.getExternalFilesDirs(null);
        if (externalFilesDirs != null) {
            for (int i = 0; i < externalFilesDirs.length; i++) {
                File dir = externalFilesDirs[i];
                if (dir == null) {
                    continue;
                }
                if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(dir))) {
                    continue;
                }
                if (!dir.exists() && !dir.mkdirs()) {
                    continue;
                }
                boolean isPrimary = (i == 0);
                boolean isRemovable = !isPrimary;
                String id = isPrimary ? STORAGE_ID_PRIMARY : dir.getAbsolutePath();
                String label = isPrimary ? "Internal storage" : dir.getName();
                if (storageManager != null) {
                    StorageVolume volume = storageManager.getStorageVolume(dir);
                    if (volume != null) {
                        if (!Environment.MEDIA_MOUNTED.equals(volume.getState())) {
                            continue;
                        }
                        isPrimary = volume.isPrimary();
                        isRemovable = volume.isRemovable();
                        String uuid = volume.getUuid();
                        id =
                                isPrimary
                                        ? STORAGE_ID_PRIMARY
                                        : (!TextUtils.isEmpty(uuid) ? uuid : dir.getAbsolutePath());
                        String description = volume.getDescription(mContext);
                        if (!TextUtils.isEmpty(description)) {
                            label = description;
                        }
                    }
                }
                if (TextUtils.isEmpty(label)) {
                    label = isPrimary ? "Internal storage" : id;
                }
                if (!seenIds.add(id)) {
                    continue;
                }
                try {
                    StatFs statFs = new StatFs(dir.getAbsolutePath());
                    volumes.add(
                            new StorageVolumeInfo(
                                    id,
                                    label,
                                    dir,
                                    statFs.getTotalBytes(),
                                    statFs.getAvailableBytes(),
                                    isPrimary,
                                    isRemovable));
                } catch (IllegalArgumentException e) {
                    Log.w(TAG, "Storage volume unavailable while reading stats: " + dir, e);
                }
            }
        }
        return volumes;
    }

    /** Returns the volume that automatic selection currently resolves to, or {@code null}. */
    @AnyThread
    @Nullable
    public StorageVolumeInfo getAutoSelectedStorageVolume() {
        return selectAutoVolume(getAvailableStorageVolumes());
    }

    /**
     * Returns the currently active storage volume based on user preference, or {@code null} if the
     * selected volume is not mounted.
     */
    @AnyThread
    @Nullable
    public StorageVolumeInfo getSelectedStorageVolume() {
        String selectedId = CommonPreferences.getRecordingStorageId(mContext);
        return resolveSelectedVolume(getAvailableStorageVolumes(), selectedId);
    }

    /** Returns the path to DVR recording data directory. This can take for a while sometimes. */
    @WorkerThread
    @Nullable
    public File getRecordingRootDataDirectory() {
        SoftPreconditions.checkState(Looper.myLooper() != Looper.getMainLooper());
        MountedStorageStatus status = mMountedStorageStatus;
        if (status.mStorageMountedDir == null) {
            return null;
        }
        return buildRecordingDataDirectory(status.mStorageMountedDir);
    }

    /**
     * Returns the DVR recording data directories across all currently mounted storage volumes.
     *
     * <p>Used for storage cleanup so orphaned recordings on any mounted volume are removed even if
     * the active recording storage setting was changed.
     */
    @WorkerThread
    @NonNull
    public List<File> getAllRecordingRootDataDirectories() {
        SoftPreconditions.checkState(Looper.myLooper() != Looper.getMainLooper());
        List<File> result = new ArrayList<>();
        for (StorageVolumeInfo volume : getAvailableStorageVolumes()) {
            File recordingDir = buildRecordingDataDirectory(volume.getRootDir());
            if (recordingDir != null) {
                result.add(recordingDir);
            }
        }
        return result;
    }

    @Nullable
    private File buildRecordingDataDirectory(@Nullable File root) {
        String rootPath;
        try {
            rootPath = root != null ? root.getCanonicalPath() : null;
        } catch (IOException | SecurityException e) {
            return null;
        }
        return rootPath == null ? null : new File(rootPath + RECORDING_DATA_SUB_PATH);
    }

    /**
     * Returns the current storage status for DVR recordings.
     *
     * @return {@link StorageStatus}
     */
    @AnyThread
    public @StorageStatus int getDvrStorageStatus() {
        MountedStorageStatus status = mMountedStorageStatus;
        if (status.mStorageMountedDir == null) {
            return STORAGE_STATUS_MISSING;
        }
        if (!Environment.MEDIA_MOUNTED.equals(
                Environment.getExternalStorageState(status.mStorageMountedDir))) {
            return STORAGE_STATUS_MISSING;
        }
        if (CommonFeatures.FORCE_RECORDING_UNTIL_NO_SPACE.isEnabled(mContext)) {
            return STORAGE_STATUS_OK;
        }
        if (status.mStorageMountedCapacity < MIN_STORAGE_SIZE_FOR_DVR_IN_BYTES) {
            return STORAGE_STATUS_TOTAL_CAPACITY_TOO_SMALL;
        }
        try {
            StatFs statFs = new StatFs(status.mStorageMountedDir.toString());
            if (statFs.getAvailableBytes() < MIN_FREE_STORAGE_SIZE_FOR_DVR_IN_BYTES) {
                return STORAGE_STATUS_FREE_SPACE_INSUFFICIENT;
            }
        } catch (IllegalArgumentException e) {
            // In rare cases, storage status change was not notified yet.
            Log.w(TAG, "Error getting Dvr Storage Status.", e);
            return STORAGE_STATUS_FREE_SPACE_INSUFFICIENT;
        }
        return STORAGE_STATUS_OK;
    }

    /**
     * Returns whether the storage has sufficient storage.
     *
     * @return {@code true} when there is sufficient storage, {@code false} otherwise
     */
    public boolean isStorageSufficient() {
        return getDvrStorageStatus() == STORAGE_STATUS_OK;
    }

    /**
     * Returns whether the specific recording directory is still mounted and has sufficient free
     * space to continue recording.
     */
    @AnyThread
    public boolean isStorageSufficientForDirectory(@Nullable File dir) {
        if (dir == null) {
            return false;
        }
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(dir))) {
            return false;
        }
        if (CommonFeatures.FORCE_RECORDING_UNTIL_NO_SPACE.isEnabled(mContext)) {
            return true;
        }
        try {
            StatFs statFs = new StatFs(dir.getAbsolutePath());
            return statFs.getTotalBytes() >= MIN_STORAGE_SIZE_FOR_DVR_IN_BYTES
                    && statFs.getAvailableBytes() >= MIN_FREE_STORAGE_SIZE_FOR_DVR_IN_BYTES;
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "Error checking storage space for " + dir, e);
            return false;
        }
    }

    /** APPs that want to clean up DB for recordings should override this method to do the job. */
    protected void cleanUpDbIfNeeded() {}

    @Nullable
    private static StorageVolumeInfo resolveSelectedVolume(
            List<StorageVolumeInfo> volumes, String selectedId) {
        if (TextUtils.isEmpty(selectedId)) {
            return selectAutoVolume(volumes);
        }
        for (StorageVolumeInfo volume : volumes) {
            if (selectedId.equals(volume.getId())) {
                return volume;
            }
        }
        return null;
    }

    @Nullable
    private static StorageVolumeInfo selectAutoVolume(List<StorageVolumeInfo> volumes) {
        if (volumes.isEmpty()) {
            return null;
        }
        StorageVolumeInfo bestRemovableSufficient = null;
        StorageVolumeInfo bestAnySufficient = null;
        StorageVolumeInfo bestRemovableCapacity = null;
        StorageVolumeInfo bestAnyCapacity = null;
        StorageVolumeInfo largestTotal = null;
        for (StorageVolumeInfo volume : volumes) {
            if (volume.hasSufficientSpace()) {
                if (volume.isRemovable()
                        && (bestRemovableSufficient == null
                                || volume.getAvailableBytes()
                                        > bestRemovableSufficient.getAvailableBytes())) {
                    bestRemovableSufficient = volume;
                }
                if (bestAnySufficient == null
                        || volume.getAvailableBytes() > bestAnySufficient.getAvailableBytes()) {
                    bestAnySufficient = volume;
                }
            }
            if (volume.meetsMinimumCapacity()) {
                if (volume.isRemovable()
                        && (bestRemovableCapacity == null
                                || volume.getAvailableBytes()
                                        > bestRemovableCapacity.getAvailableBytes())) {
                    bestRemovableCapacity = volume;
                }
                if (bestAnyCapacity == null
                        || volume.getAvailableBytes() > bestAnyCapacity.getAvailableBytes()) {
                    bestAnyCapacity = volume;
                }
            }
            if (largestTotal == null || volume.getTotalBytes() > largestTotal.getTotalBytes()) {
                largestTotal = volume;
            }
        }
        if (bestRemovableSufficient != null) {
            return bestRemovableSufficient;
        }
        if (bestAnySufficient != null) {
            return bestAnySufficient;
        }
        if (bestRemovableCapacity != null) {
            return bestRemovableCapacity;
        }
        if (bestAnyCapacity != null) {
            return bestAnyCapacity;
        }
        return largestTotal;
    }

    private MountedStorageStatus getStorageStatusInternal() {
        String selectedId = CommonPreferences.getRecordingStorageId(mContext);
        List<StorageVolumeInfo> volumes = getAvailableStorageVolumes();
        StorageVolumeInfo selected = resolveSelectedVolume(volumes, selectedId);
        if (selected != null) {
            return new MountedStorageStatus(
                    true, selected.getRootDir(), selected.getTotalBytes(), selected.getId());
        }
        if (!TextUtils.isEmpty(selectedId)) {
            // User explicitly selected a specific volume that is currently disconnected.
            return new MountedStorageStatus(false, null, 0L, selectedId);
        }
        // Fallback when getExternalFilesDirs returns nothing (e.g. legacy or test environments).
        boolean storageMounted =
                Environment.getExternalStorageState().equals(Environment.MEDIA_MOUNTED);
        File storageMountedDir = storageMounted ? mContext.getExternalFilesDir(null) : null;
        if (storageMountedDir == null && storageMounted) {
            storageMountedDir = Environment.getExternalStorageDirectory();
        }
        storageMounted = storageMounted && storageMountedDir != null;
        long storageMountedCapacity = 0L;
        if (storageMounted) {
            try {
                StatFs statFs = new StatFs(storageMountedDir.toString());
                storageMountedCapacity = statFs.getTotalBytes();
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "Storage mount status was changed.", e);
                storageMounted = false;
                storageMountedDir = null;
            }
        }
        return new MountedStorageStatus(
                storageMounted,
                storageMountedDir,
                storageMountedCapacity,
                storageMounted ? STORAGE_ID_PRIMARY : null);
    }
}
