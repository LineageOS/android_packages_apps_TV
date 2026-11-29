/*
 * Copyright (C) 2026 The Android Open Source Project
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
 * limitations under the License.
 */

package com.android.tv.ui.sidepanel;

import android.content.Context;
import android.text.TextUtils;
import android.text.format.Formatter;

import com.android.tv.R;
import com.android.tv.TvSingletons;
import com.android.tv.common.CommonPreferences;
import com.android.tv.common.recording.RecordingStorageStatusManager;
import com.android.tv.common.recording.RecordingStorageStatusManager.StorageVolumeInfo;

import java.util.ArrayList;
import java.util.List;

/** Side panel fragment allowing the user to select where DVR recordings are stored. */
public class DvrStorageFragment extends SideFragment<Item> {
    private static final String TRACKER_LABEL = "recording storage";

    private RecordingStorageStatusManager mStorageStatusManager;
    private int mInitialSelectedPosition;

    private final RecordingStorageStatusManager.OnStorageVolumesChangedListener
            mVolumesChangedListener =
                    () -> {
                        if (isAdded() && getView() != null) {
                            setItems(getItemList());
                        }
                    };

    @Override
    protected String getTitle() {
        return getString(R.string.settings_dvr_storage);
    }

    @Override
    public String getTrackerLabel() {
        return TRACKER_LABEL;
    }

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        mStorageStatusManager =
                TvSingletons.getSingletons(context).getRecordingStorageStatusManager();
    }

    @Override
    public void onStart() {
        super.onStart();
        mStorageStatusManager.addVolumesChangedListener(mVolumesChangedListener);
    }

    @Override
    public void onResume() {
        super.onResume();
        setSelectedPosition(mInitialSelectedPosition);
    }

    @Override
    public void onStop() {
        mStorageStatusManager.removeVolumesChangedListener(mVolumesChangedListener);
        super.onStop();
    }

    @Override
    protected List<Item> getItemList() {
        List<Item> items = new ArrayList<>();
        Context context = getContext();
        String selectedId = CommonPreferences.getRecordingStorageId(context);
        List<StorageVolumeInfo> volumes = mStorageStatusManager.getAvailableStorageVolumes();
        StorageVolumeInfo autoVolume = mStorageStatusManager.getAutoSelectedStorageVolume();

        mInitialSelectedPosition = 0;

        String autoDescription;
        if (autoVolume != null) {
            autoDescription =
                    getString(
                            R.string.settings_dvr_storage_auto_current,
                            autoVolume.getLabel(),
                            Formatter.formatShortFileSize(context, autoVolume.getAvailableBytes()));
        } else {
            autoDescription = getString(R.string.settings_dvr_storage_auto_description);
        }
        items.add(
                new StorageRadioItem(
                        CommonPreferences.RECORDING_STORAGE_AUTO,
                        getString(R.string.settings_dvr_storage_auto),
                        autoDescription,
                        TextUtils.isEmpty(selectedId)));

        boolean matchedSelected = TextUtils.isEmpty(selectedId);
        for (StorageVolumeInfo volume : volumes) {
            boolean isSelected = selectedId.equals(volume.getId());
            if (isSelected) {
                matchedSelected = true;
                mInitialSelectedPosition = items.size();
            }
            String free = Formatter.formatShortFileSize(context, volume.getAvailableBytes());
            String total = Formatter.formatShortFileSize(context, volume.getTotalBytes());
            String description;
            if (!volume.meetsMinimumCapacity()) {
                description = getString(R.string.settings_dvr_storage_volume_too_small, free, total);
            } else if (!volume.hasSufficientSpace()) {
                description = getString(R.string.settings_dvr_storage_volume_low_space, free, total);
            } else {
                description = getString(R.string.settings_dvr_storage_volume_space, free, total);
            }
            items.add(new StorageRadioItem(volume.getId(), volume.getLabel(), description, isSelected));
        }

        if (!matchedSelected) {
            mInitialSelectedPosition = items.size();
            items.add(
                    new StorageRadioItem(
                            selectedId,
                            getString(R.string.settings_dvr_storage_disconnected),
                            getString(R.string.settings_dvr_storage_disconnected_description, selectedId),
                            true));
        }
        return items;
    }

    private class StorageRadioItem extends RadioButtonItem {
        private final String mStorageId;
        private final boolean mChecked;

        private StorageRadioItem(
                String storageId, String title, String description, boolean checked) {
            super(title, description);
            mStorageId = storageId;
            mChecked = checked;
        }

        @Override
        protected void onUpdate() {
            super.onUpdate();
            setChecked(mChecked);
        }

        @Override
        protected void onSelected() {
            super.onSelected();
            mStorageStatusManager.removeVolumesChangedListener(mVolumesChangedListener);
            CommonPreferences.setRecordingStorageId(getContext(), mStorageId);
            mStorageStatusManager.refreshStorageStatus();
            closeFragment();
        }
    }
}
