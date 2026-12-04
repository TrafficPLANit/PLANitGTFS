package org.goplanit.gtfs.test;

import org.goplanit.gtfs.converter.GtfsReaderSettings;
import org.goplanit.gtfs.converter.GtfsReaderSettingsSchema;
import org.goplanit.gtfs.converter.GtfsReaderYamlKeyedSettings;
import org.goplanit.gtfs.converter.intermodal.GtfsIntermodalReaderSettings;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderYamlKeyedSettings;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderYamlKeyedSettings;
import org.goplanit.utils.settings.SettingsCoverage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests that every setting of the GTFS readers reaches the settings files: every method changing settings is a key,
 * covered by one, or is marked as having none. The settings classes whose keys sit in a YAML keyed class keep them
 * apart
 *
 * @author markr
 */
public class GtfsSettingsCoverageTest {

  /** the coverage of every settings class the GTFS intermodal reader settings reach, the services and stops settings */
  private static final SettingsCoverage COVERAGE = SettingsCoverage.of(GtfsIntermodalReaderSettings.class);

  /** each settings class with keys and methods for code, and the YAML keyed class it extends that holds its keys */
  private static final Map<Class<?>, Class<?>> YAML_KEYED_CLASS_BY_SETTINGS_CLASS = Map.of(
      GtfsReaderSettings.class, GtfsReaderYamlKeyedSettings.class,
      GtfsServicesReaderSettings.class, GtfsServicesReaderYamlKeyedSettings.class,
      GtfsZoningReaderSettings.class, GtfsZoningReaderYamlKeyedSettings.class);

  /** Every method changing settings has exactly one marker */
  @Test
  public void everyMethodChangingSettingsHasExactlyOneMarker() {
    assertEquals(List.of(), COVERAGE.findUnmarkedMethodsChangingSettings());
  }

  /** Every getter of nested settings is a section, a file reference, the read of a key, or marked as no key */
  @Test
  public void everyGetterOfNestedSettingsIsMarked() {
    assertEquals(List.of(), COVERAGE.findUnmarkedGettersOfNestedSettings());
  }

  /** Every key has a read of the same key, so settings can be written out */
  @Test
  public void everyKeyHasARead() {
    assertEquals(List.of(), COVERAGE.findKeysWithoutRead());
  }

  /** Every key a convenience is covered by exists, a key of a nested section found through the path of its sections */
  @Test
  public void everyCoveringKeyExists() {
    assertEquals(List.of(), COVERAGE.findUnknownCoveringKeys());
  }

  /**
   * Each settings class with a YAML keyed class extends it directly, declares and overrides no key, and its YAML keyed
   * class declares only keys, its reset and its logSettings(int)
   */
  @Test
  public void yamlKeyedClassesHoldOnlyTheKeys() {
    assertEquals(List.of(), SettingsCoverage.findYamlKeyedSplitProblems(YAML_KEYED_CLASS_BY_SETTINGS_CLASS));
  }

  /** Every settings class filling a section of the reader's files is made from them through its class */
  @Test
  public void everySettingsClassFillingASectionHasCreateFromYaml() {
    assertEquals(List.of(), COVERAGE.findSettingsClassesWithoutCreateFromYaml(GtfsReaderSettingsSchema.SCHEMA));
  }
}
