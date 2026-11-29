/*
 * Copyright (C) 2017 The Android Open Source Project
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

package com.android.tv.tuner.data;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import android.media.tv.TvContract.Programs.Genres;

import com.android.tv.testing.constants.ConfigConstants;
import com.android.tv.tuner.data.PsiData.PatItem;
import com.android.tv.tuner.data.PsiData.PmtItem;
import com.android.tv.tuner.data.PsipData.ContentAdvisoryDescriptor;
import com.android.tv.tuner.data.PsipData.EitItem;
import com.android.tv.tuner.data.PsipData.EttItem;
import com.android.tv.tuner.data.PsipData.MgtItem;
import com.android.tv.tuner.data.PsipData.ParentalRatingDescriptor;
import com.android.tv.tuner.data.PsipData.RatingRegion;
import com.android.tv.tuner.data.PsipData.RegionalRating;
import com.android.tv.tuner.data.PsipData.SdtItem;
import com.android.tv.tuner.data.PsipData.TsDescriptor;
import com.android.tv.tuner.data.PsipData.VctItem;
import com.android.tv.tuner.util.ByteArrayBuffer;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests for {@link com.android.tv.tuner.data.SectionParser}. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = ConfigConstants.SDK)
public class SectionParserTest {
    private static final Map<String, String> US_RATING_MAP = new HashMap<>();
    private static final int RATING_REGION_US = 1;

    static {
        // These mappings are from table 3 of ANSI-CEA-766-D
        US_RATING_MAP.put("1 0 0 0 0 0 0 X", ""); // TV-None
        US_RATING_MAP.put("0 0 0 0 0 1 0 X", "com.android.tv/US_TV/US_TV_Y");
        US_RATING_MAP.put("0 0 0 0 0 2 0 X", "com.android.tv/US_TV/US_TV_Y7");
        US_RATING_MAP.put("0 0 0 0 0 2 1 X", "com.android.tv/US_TV/US_TV_Y7/US_TV_FV");
        US_RATING_MAP.put("2 0 0 0 0 0 0 X", "com.android.tv/US_TV/US_TV_G");
        US_RATING_MAP.put("3 0 0 0 0 0 0 X", "com.android.tv/US_TV/US_TV_PG");
        US_RATING_MAP.put("3 1 0 0 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D");
        US_RATING_MAP.put("3 0 1 0 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_L");
        US_RATING_MAP.put("3 0 0 1 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_S");
        US_RATING_MAP.put("3 0 0 0 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_V");
        US_RATING_MAP.put("3 1 1 0 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_L");
        US_RATING_MAP.put("3 1 0 1 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_S");
        US_RATING_MAP.put("3 1 0 0 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_V");
        US_RATING_MAP.put("3 0 1 1 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_L/US_TV_S");
        US_RATING_MAP.put("3 0 1 0 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_L/US_TV_V");
        US_RATING_MAP.put("3 0 0 1 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "3 1 1 1 0 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_L/US_TV_S");
        US_RATING_MAP.put(
                "3 1 1 0 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_L/US_TV_V");
        US_RATING_MAP.put(
                "3 1 0 1 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "3 0 1 1 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_L/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "3 1 1 1 1 0 0 X", "com.android.tv/US_TV/US_TV_PG/US_TV_D/US_TV_L/US_TV_S/US_TV_V");
        US_RATING_MAP.put("4 0 0 0 0 0 0 X", "com.android.tv/US_TV/US_TV_14");
        US_RATING_MAP.put("4 1 0 0 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D");
        US_RATING_MAP.put("4 0 1 0 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_L");
        US_RATING_MAP.put("4 0 0 1 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_S");
        US_RATING_MAP.put("4 0 0 0 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_V");
        US_RATING_MAP.put("4 1 1 0 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_L");
        US_RATING_MAP.put("4 1 0 1 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_S");
        US_RATING_MAP.put("4 1 0 0 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_V");
        US_RATING_MAP.put("4 0 1 1 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_L/US_TV_S");
        US_RATING_MAP.put("4 0 1 0 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_L/US_TV_V");
        US_RATING_MAP.put("4 0 0 1 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "4 1 1 1 0 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_L/US_TV_S");
        US_RATING_MAP.put(
                "4 1 1 0 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_L/US_TV_V");
        US_RATING_MAP.put(
                "4 1 0 1 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "4 0 1 1 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_L/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "4 1 1 1 1 0 0 X", "com.android.tv/US_TV/US_TV_14/US_TV_D/US_TV_L/US_TV_S/US_TV_V");
        US_RATING_MAP.put("5 0 0 0 0 0 0 X", "com.android.tv/US_TV/US_TV_MA");
        US_RATING_MAP.put("5 0 1 0 0 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_L");
        US_RATING_MAP.put("5 0 0 1 0 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_S");
        US_RATING_MAP.put("5 0 0 0 1 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_V");
        US_RATING_MAP.put("5 0 1 1 0 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_L/US_TV_S");
        US_RATING_MAP.put("5 0 1 0 1 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_L/US_TV_V");
        US_RATING_MAP.put("5 0 0 1 1 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_S/US_TV_V");
        US_RATING_MAP.put(
                "5 0 1 1 1 0 0 X", "com.android.tv/US_TV/US_TV_MA/US_TV_L/US_TV_S/US_TV_V");
        US_RATING_MAP.put("X X X X X X X 1", ""); // MPAA-N/A
        US_RATING_MAP.put("X X X X X X X 2", "com.android.tv/US_MV/US_MV_G");
        US_RATING_MAP.put("X X X X X X X 3", "com.android.tv/US_MV/US_MV_PG");
        US_RATING_MAP.put("X X X X X X X 4", "com.android.tv/US_MV/US_MV_PG13");
        US_RATING_MAP.put("X X X X X X X 5", "com.android.tv/US_MV/US_MV_R");
        US_RATING_MAP.put("X X X X X X X 6", "com.android.tv/US_MV/US_MV_NC17");
        // MPAA-X was replaced by NC17
        US_RATING_MAP.put("X X X X X X X 7", "com.android.tv/US_MV/US_MV_NC17");
        US_RATING_MAP.put("X X X X X X X 8", ""); // MPAA - Not Rated
    }

    @Test
    public void testGenerateContentRating_emptyInput() {
        assertThat(SectionParser.generateContentRating(new ArrayList<TsDescriptor>())).isEmpty();
    }

    @Test
    public void testGenerateContentRating_validInputs() {
        for (Map.Entry<String, String> entry : US_RATING_MAP.entrySet()) {
            RatingRegion ratingRegion = createRatingRegionForTest(entry.getKey(), RATING_REGION_US);
            ContentAdvisoryDescriptor descriptor = createDescriptorForTest(ratingRegion);
            assertWithMessage("key = " + entry.getKey())
                    .that(
                            SectionParser.generateContentRating(
                                    Collections.singletonList((TsDescriptor) descriptor)))
                    .isEqualTo(entry.getValue());
        }
    }

    @Test
    public void testGenerateContentRating_invalidInput() {
        // Invalid because the value of the first dimension is lost.
        RatingRegion ratingRegion = createRatingRegionForTest("X 1 0 0 0 0 0 X", RATING_REGION_US);
        ContentAdvisoryDescriptor descriptor = createDescriptorForTest(ratingRegion);
        assertThat(
                        SectionParser.generateContentRating(
                                Collections.singletonList((TsDescriptor) descriptor)))
                .isEmpty();
    }

    @Test
    public void testGenerateContentRating_multipleRatings() {
        // TV-MA
        RatingRegion ratingRegionTv =
                createRatingRegionForTest("5 0 0 0 0 0 0 X", RATING_REGION_US);
        // MPAA-R
        RatingRegion ratingRegionMv =
                createRatingRegionForTest("X X X X X X X 5", RATING_REGION_US);
        ContentAdvisoryDescriptor descriptorTv = createDescriptorForTest(ratingRegionTv);
        ContentAdvisoryDescriptor descriptorMv = createDescriptorForTest(ratingRegionMv);
        assertThat(
                        SectionParser.generateContentRating(
                                Arrays.<TsDescriptor>asList(descriptorTv, descriptorMv)))
                .isEqualTo("com.android.tv/US_MV/US_MV_R,com.android.tv/US_TV/US_TV_MA");
    }

    @Test
    public void testGenerateContentRating_dvbParentalRating() {
        HashMap<String, Integer> frRatings = new HashMap<>();
        frRatings.put("FRA", 12);
        ParentalRatingDescriptor frDescriptor = new ParentalRatingDescriptor(frRatings);
        assertThat(
                        SectionParser.generateContentRating(
                                Collections.singletonList((TsDescriptor) frDescriptor)))
                .isEqualTo("com.android.tv/FR_DVB/FR_DVB_12");

        HashMap<String, Integer> deRatings = new HashMap<>();
        deRatings.put("DEU", 16);
        ParentalRatingDescriptor deDescriptor = new ParentalRatingDescriptor(deRatings);
        assertThat(
                        SectionParser.generateContentRating(
                                Collections.singletonList((TsDescriptor) deDescriptor)))
                .isEqualTo("com.android.tv/DVB/DVB_16");
    }

    @Test
    public void testParseDvbEit_presentAndScheduleWithDescriptors() {
        List<EitItem> parsedItems = new ArrayList<>();
        int[] parsedMeta = new int[4];
        SectionParser parser =
                new SectionParser(
                        new SectionParser.OutputListener() {
                            @Override
                            public void onPatParsed(List<PatItem> items) {}

                            @Override
                            public void onPmtParsed(int programNumber, List<PmtItem> items) {}

                            @Override
                            public void onMgtParsed(List<MgtItem> items) {}

                            @Override
                            public void onVctParsed(
                                    List<VctItem> items,
                                    int sectionNumber,
                                    int lastSectionNumber) {}

                            @Override
                            public void onEitParsed(int sourceId, List<EitItem> items) {}

                            @Override
                            public void onDvbEitParsed(
                                    int tableId,
                                    int serviceId,
                                    int transportStreamId,
                                    int originalNetworkId,
                                    int sectionNumber,
                                    int lastSectionNumber,
                                    int segmentLastSectionNumber,
                                    List<EitItem> items) {
                                parsedMeta[0] = tableId;
                                parsedMeta[1] = serviceId;
                                parsedMeta[2] = transportStreamId;
                                parsedMeta[3] = originalNetworkId;
                                parsedItems.addAll(items);
                            }

                            @Override
                            public void onEttParsed(int sourceId, List<EttItem> descriptions) {}

                            @Override
                            public void onSdtParsed(List<SdtItem> items) {}
                        });

        // Build descriptors: 0-length unknown descriptor (must not abort loop), Short Event (0x4D),
        // two chained Extended Event (0x4E) descriptors with UTF-8 prefix only on the first,
        // Content descriptor (0x54, News), and Parental Rating (0x55, FRA rating=7 -> age 10).
        byte[] title = "\u0015Journal télévisé".getBytes(StandardCharsets.UTF_8);
        byte[] shortText = "\u0015Édition du soir".getBytes(StandardCharsets.UTF_8);
        byte[] extPart0 = "\u0015Actualités ".getBytes(StandardCharsets.UTF_8);
        byte[] extPart1 = "nationales\u008aMétéo".getBytes(StandardCharsets.UTF_8);

        ByteArrayBuffer desc = new ByteArrayBuffer(128);
        // 0-length descriptor
        desc.append(0x5f);
        desc.append(0x00);
        // Short event descriptor (0x4D)
        desc.append(0x4d);
        desc.append(3 + 1 + title.length + 1 + shortText.length);
        desc.append("fre".getBytes(StandardCharsets.ISO_8859_1), 0, 3);
        desc.append(title.length);
        desc.append(title, 0, title.length);
        desc.append(shortText.length);
        desc.append(shortText, 0, shortText.length);
        // Extended event descriptor #0 (0x4E)
        desc.append(0x4e);
        desc.append(1 + 3 + 1 + 1 + extPart0.length);
        desc.append(0x01); // descriptor_number=0, last_descriptor_number=1
        desc.append("fre".getBytes(StandardCharsets.ISO_8859_1), 0, 3);
        desc.append(0x00); // length_of_items
        desc.append(extPart0.length);
        desc.append(extPart0, 0, extPart0.length);
        // Extended event descriptor #1 (0x4E)
        desc.append(0x4e);
        desc.append(1 + 3 + 1 + 1 + extPart1.length);
        desc.append(0x11); // descriptor_number=1, last_descriptor_number=1
        desc.append("fre".getBytes(StandardCharsets.ISO_8859_1), 0, 3);
        desc.append(0x00); // length_of_items
        desc.append(extPart1.length);
        desc.append(extPart1, 0, extPart1.length);
        // Content descriptor (0x54): level1=2 (News), level2=0
        desc.append(0x54);
        desc.append(0x02);
        desc.append(0x20);
        desc.append(0x00);
        // Parental rating descriptor (0x55): FRA, rating=7 (age 10)
        desc.append(0x55);
        desc.append(0x04);
        desc.append("FRA".getBytes(StandardCharsets.ISO_8859_1), 0, 3);
        desc.append(0x07);

        // Build DVB EIT table 0x51 section for MJD 51544 (2000-01-01) 19:30:00 UTC, duration 01:05:00
        byte[] section =
                buildDvbEitSection(
                        0x51,
                        /* serviceId= */ 1537,
                        /* tsid= */ 6,
                        /* onid= */ 8442,
                        /* eventId= */ 42,
                        /* mjd= */ 51544,
                        /* startBcd= */ new byte[] {0x19, 0x30, 0x00},
                        /* durBcd= */ new byte[] {0x01, 0x05, 0x00},
                        desc.toByteArray());
        ByteArrayBuffer buf = new ByteArrayBuffer(section.length);
        buf.append(section, 0, section.length);
        parser.parseSections(buf);

        assertThat(parsedMeta).isEqualTo(new int[] {0x51, 1537, 6, 8442});
        assertThat(parsedItems).hasSize(1);
        EitItem item = parsedItems.get(0);
        assertThat(item.getEventId()).isEqualTo(42);
        assertThat(item.getTitleText()).isEqualTo("Journal télévisé");
        assertThat(item.getDescription()).isEqualTo("Édition du soir\nActualités nationales\nMétéo");
        // 2000-01-01T19:30:00Z = 946684800 + 19*3600 + 30*60 = 946755000 seconds
        assertThat(item.getStartTimeUtcMillis()).isEqualTo(946755000_000L);
        assertThat(item.getLengthInSecond()).isEqualTo(3900);
        assertThat(item.getEndTimeUtcMillis()).isEqualTo((946755000L + 3900L) * 1000L);
        assertThat(item.getCanonicalGenre()).isEqualTo(Genres.encode(Genres.NEWS));
        assertThat(item.getContentRating()).isEqualTo("com.android.tv/FR_DVB/FR_DVB_10");
    }

    private static byte[] buildDvbEitSection(
            int tableId,
            int serviceId,
            int tsid,
            int onid,
            int eventId,
            int mjd,
            byte[] startBcd,
            byte[] durBcd,
            byte[] descriptors) {
        int sectionLength = 11 + 12 + descriptors.length + 4;
        byte[] data = new byte[3 + sectionLength];
        data[0] = (byte) tableId;
        data[1] = (byte) (0xf0 | ((sectionLength >> 8) & 0x0f));
        data[2] = (byte) (sectionLength & 0xff);
        data[3] = (byte) ((serviceId >> 8) & 0xff);
        data[4] = (byte) (serviceId & 0xff);
        data[5] = (byte) 0xc3; // version=1, current_next=1
        data[6] = 0x00; // section_number
        data[7] = 0x00; // last_section_number
        data[8] = (byte) ((tsid >> 8) & 0xff);
        data[9] = (byte) (tsid & 0xff);
        data[10] = (byte) ((onid >> 8) & 0xff);
        data[11] = (byte) (onid & 0xff);
        data[12] = 0x00; // segment_last_section_number
        data[13] = (byte) tableId; // last_table_id
        data[14] = (byte) ((eventId >> 8) & 0xff);
        data[15] = (byte) (eventId & 0xff);
        data[16] = (byte) ((mjd >> 8) & 0xff);
        data[17] = (byte) (mjd & 0xff);
        data[18] = startBcd[0];
        data[19] = startBcd[1];
        data[20] = startBcd[2];
        data[21] = durBcd[0];
        data[22] = durBcd[1];
        data[23] = durBcd[2];
        data[24] = (byte) (0x80 | ((descriptors.length >> 8) & 0x0f));
        data[25] = (byte) (descriptors.length & 0xff);
        System.arraycopy(descriptors, 0, data, 26, descriptors.length);

        int crc = 0xffffffff;
        for (int i = 0; i < data.length - 4; i++) {
            int index = ((crc >> 24) ^ (data[i] & 0xff)) & 0xff;
            crc = SectionParser.CRC_TABLE[index] ^ (crc << 8);
        }
        int crcPos = data.length - 4;
        data[crcPos] = (byte) ((crc >> 24) & 0xff);
        data[crcPos + 1] = (byte) ((crc >> 16) & 0xff);
        data[crcPos + 2] = (byte) ((crc >> 8) & 0xff);
        data[crcPos + 3] = (byte) (crc & 0xff);
        return data;
    }

    private static RatingRegion createRatingRegionForTest(String values, int region) {
        String[] valueArray = values.split(" ");
        List<RegionalRating> regionalRatings = new ArrayList<>();
        for (int i = 0; i < valueArray.length; i++) {
            try {
                int value = Integer.valueOf(valueArray[i]);
                if (value != 0) {
                    // value 0 means the dimension should be omitted from the descriptor
                    regionalRatings.add(new RegionalRating(i, value));
                }
            } catch (NumberFormatException e) {
                // do nothing
            }
        }
        return new RatingRegion(region, "", regionalRatings);
    }

    private static ContentAdvisoryDescriptor createDescriptorForTest(RatingRegion... regions) {
        return new ContentAdvisoryDescriptor(Arrays.asList(regions));
    }
}
