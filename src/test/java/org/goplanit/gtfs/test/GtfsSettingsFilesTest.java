package org.goplanit.gtfs.test;

import org.goplanit.gtfs.converter.intermodal.GtfsIntermodalReaderSettings;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.logging.Logging;
import org.goplanit.utils.geo.PlanitJtsUtils;
import org.goplanit.utils.id.IdMapperType;
import org.goplanit.utils.locale.CountryNames;
import org.goplanit.utils.misc.FileUtils;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.settings.SettingsSource;
import org.goplanit.utils.settings.UserOverride;
import org.goplanit.utils.settings.problem.SettingsProblemKind;
import org.goplanit.utils.test.SettingsYamlAssertionUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;

import java.io.IOException;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the settings files of the GTFS services, stops and intermodal readers: every key of the services and of the
 * stops settings read from a file and written out again, their global defaults written out, a reset, files of another
 * header refused, the files the intermodal file names, the shared keys of a file named for both reaching both, the
 * sections each reader takes, the route type choice and the route types, the time periods, the corrections by GTFS
 * stop id with their reasons, the diagnostics folder, and values the settings refuse
 *
 * @author markr
 */
public class GtfsSettingsFilesTest {

  /** the folder of the kept settings files, absolute so a relative path in them resolves to one */
  private static final Path SETTINGS_DIR = Path.of("src", "test", "resources", "settings").toAbsolutePath();

  /** the kept file of every key not at its default, of the services reader */
  private static final Path SERVICES_EVERY_KEY_NOT_DEFAULT_FILE =
      SETTINGS_DIR.resolve("gtfs_services_reader_every_key_not_default.yaml");

  /** the kept file of every key not at its default, of the stops (zoning) reader */
  private static final Path ZONING_EVERY_KEY_NOT_DEFAULT_FILE =
      SETTINGS_DIR.resolve("gtfs_zoning_reader_every_key_not_default.yaml");

  /** the folder of the full defaults files shipped in the jar */
  private static final Path DEFAULTS_DIR =
      Path.of("src", "main", "resources", "settings", "defaults", "converter", "reader").toAbsolutePath();

  /** the full defaults file of the services reader */
  private static final Path SERVICES_DEFAULTS_FILE = DEFAULTS_DIR.resolve("gtfs_services_reader_defaults.yaml");

  /** the full defaults file of the stops (zoning) reader */
  private static final Path ZONING_DEFAULTS_FILE = DEFAULTS_DIR.resolve("gtfs_zoning_reader_defaults.yaml");

  /** the full defaults file of the intermodal reader, the services and stops readers' keys inline */
  private static final Path INTERMODAL_DEFAULTS_FILE = DEFAULTS_DIR.resolve("gtfs_intermodal_reader_defaults.yaml");

  /** the header of GTFS reader settings */
  private static final String READER_HEADER = "planitGtfsReaderSettings: 1\n";

  /** the logger, giving the log output PLANit's format */
  private static Logger LOGGER = null;

  /**
   * Sources of text, one per body, in order
   *
   * @param bodies of the sources, each after its header
   * @return the sources
   */
  private static List<SettingsSource> sourcesOf(String... bodies) {
    return Arrays.stream(bodies).map(body -> SettingsSource.ofText(READER_HEADER + body)).collect(Collectors.toList());
  }

  /**
   * Intermodal reader settings made from sources of text, one per body, in order
   *
   * @param bodies of the sources, each after its header
   * @return the settings
   */
  private static GtfsIntermodalReaderSettings intermodalSettingsOf(String... bodies) {
    return GtfsIntermodalReaderSettings.createFromYaml(sourcesOf(bodies));
  }

  /**
   * Services reader settings made from sources of text, one per body, in order
   *
   * @param bodies of the sources, each after its header
   * @return the settings
   */
  private static GtfsServicesReaderSettings servicesSettingsOf(String... bodies) {
    return GtfsServicesReaderSettings.createFromYaml(sourcesOf(bodies));
  }

  /**
   * A file written in the test folder
   *
   * @param relativePath of the file in the test folder
   * @param text of the file, its header included
   * @return the file
   * @throws IOException when the file cannot be written
   */
  private Path writeFile(String relativePath, String text) throws IOException {
    return FileUtils.writeStringCreatingParentDirectories(tempDir.resolve(relativePath), text);
  }

  /**
   * Create the logger once for all tests of the class
   *
   * @throws Exception when the log file cannot be opened
   */
  @BeforeAll
  public static void setUp() throws Exception {
    if (LOGGER == null) {
      LOGGER = Logging.createLogger(GtfsSettingsFilesTest.class);
    }
  }

  /** Close the logger after all tests of the class */
  @AfterAll
  public static void tearDown() {
    Logging.closeLogger(LOGGER);
  }

  /** folder for the test files */
  @TempDir
  public Path tempDir;

  /**
   * Services and stops reader settings made from their file of every key not at its default write that file again,
   * with every key, with the keys differing from the defaults, and when made again from a file without descriptions
   */
  @Test
  public void fileWrittenAgainBySettingsMadeFromIt() throws IOException {
    SettingsYamlAssertionUtils.assertFileWrittenAgainBySettingsMadeFromIt(
        GtfsServicesReaderSettings::createFromYaml, SERVICES_EVERY_KEY_NOT_DEFAULT_FILE, tempDir);
    SettingsYamlAssertionUtils.assertFileWrittenAgainBySettingsMadeFromIt(
        GtfsZoningReaderSettings::createFromYaml, ZONING_EVERY_KEY_NOT_DEFAULT_FILE, tempDir);
  }

  /**
   * Services, stops and intermodal reader settings at their defaults each write their full defaults file, shipped in
   * the jar, and so do settings made from that file
   */
  @Test
  public void fileWrittenBySettingsAtTheirDefaults() throws IOException {
    SettingsYamlAssertionUtils.assertFileWrittenBySettingsAtTheirDefaults(
        GtfsServicesReaderSettings::createFromYaml, new GtfsServicesReaderSettings(),
        SERVICES_DEFAULTS_FILE, tempDir);
    SettingsYamlAssertionUtils.assertFileWrittenBySettingsAtTheirDefaults(
        GtfsZoningReaderSettings::createFromYaml, new GtfsZoningReaderSettings(), ZONING_DEFAULTS_FILE,
        tempDir);
    SettingsYamlAssertionUtils.assertFileWrittenBySettingsAtTheirDefaults(
        GtfsIntermodalReaderSettings::createFromYaml, new GtfsIntermodalReaderSettings(), INTERMODAL_DEFAULTS_FILE,
        tempDir.resolve("intermodal"));
  }

  /**
   * Services and stops reader settings made from their file of every key not at its default and then reset write every
   * key as settings made new do, keeping the route type choice of the file, which only a constructor sets
   */
  @Test
  public void resetGivesSettingsAsMadeNew() throws IOException {
    SettingsYamlAssertionUtils.assertResetGivesSettingsAsMadeNew(
        GtfsServicesReaderSettings::createFromYaml, GtfsServicesReaderSettings::reset,
        SERVICES_EVERY_KEY_NOT_DEFAULT_FILE, new GtfsServicesReaderSettings(RouteTypeChoice.ORIGINAL), tempDir);
    SettingsYamlAssertionUtils.assertResetGivesSettingsAsMadeNew(
        GtfsZoningReaderSettings::createFromYaml, GtfsZoningReaderSettings::reset,
        ZONING_EVERY_KEY_NOT_DEFAULT_FILE, new GtfsZoningReaderSettings(RouteTypeChoice.ORIGINAL), tempDir);
  }

  /** A file of another converter's readers is one problem, of its header */
  @Test
  public void fileOfAnotherHeaderRefused() {
    SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.WRONG_HEADER,
        () -> GtfsIntermodalReaderSettings.createFromYaml(
            List.of(SettingsSource.ofText("planitOsmConverterSettings: 1\ncountry: Australia\n"))));
  }

  /**
   * A zoning section is no key of the services reader settings ("Zoning section for the services reader"), and a
   * services section none of the intermodal reader settings, which name the files of their settings instead
   * ("Services section in the intermodal file"), each one problem naming the section
   */
  @Test
  public void sectionsOfTheOtherReadersRefused() {
    var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.UNKNOWN_KEY,
        () -> servicesSettingsOf("services:\n  dayOfWeek: MONDAY\nzoning:\n  removeUnusedTransferZones: false\n"));
    assertEquals("zoning", problem.getSubject());

    var servicesInIntermodal = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(
        SettingsProblemKind.UNKNOWN_KEY, () -> intermodalSettingsOf("services:\n  dayOfWeek: MONDAY\n"));
    assertEquals("services", servicesInIntermodal.getSubject());
  }

  /** A key of the stops settings given in the services section is one problem, of that key */
  @Test
  public void stopsKeyInTheServicesSectionRefused() {
    var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.UNKNOWN_KEY,
        () -> servicesSettingsOf("services:\n  removeUnusedTransferZones: false\n"));
    assertEquals("services.removeUnusedTransferZones", problem.getSubject());
  }

  /** Files stack in order, a later file winning */
  @Test
  public void stackedFiles() {
    var settings = servicesSettingsOf("services:\n  dayOfWeek: MONDAY\n", "services:\n  dayOfWeek: THURSDAY\n");
    assertEquals(DayOfWeek.THURSDAY, settings.getDayOfWeek());
  }

  /**
   * Each key at the top level of a file the intermodal file names for both readers reaches the services and the stops
   * settings alike, a feed read next to that file ("Feed given once")
   */
  @Test
  public void feedGivenOnce() throws IOException {
    writeFile("run/feed.yaml", READER_HEADER + "inputSource: sydney_gtfs.zip\ncountry: Australia\n" +
        "boundingArea: {box: {west: 151.1, east: 151.3, south: -33.95, north: -33.8}}\nrouteTypes-: [BUS]\n" +
        "maxFerryDistanceOutsideBoundingAreaMeters: 500\npersistDiagnostics: false\n");
    var file = writeFile("run/gtfs.yaml", READER_HEADER + "intermodal:\n  services: feed.yaml\n  zoning: feed.yaml\n");
    var settings =
        GtfsIntermodalReaderSettings.createFromYaml(List.of(SettingsSource.ofFile(file)));
    var area = PlanitJtsUtils.create2DPolygon(new Envelope(151.1, 151.3, -33.95, -33.8));
    for (var part : List.of(settings.getServiceSettings(), settings.getZoningSettings())) {
      assertEquals(tempDir.resolve("run/sydney_gtfs.zip").toUri().toURL(), part.getInputSource());
      assertEquals(CountryNames.AUSTRALIA, part.getCountryName());
      assertTrue(area.equalsTopo(part.getBoundingArea()));
      assertFalse(part.isGtfsModeActivated(RouteType.BUS));
      assertTrue(part.isGtfsModeActivated(RouteType.RAIL));
      assertEquals(500, part.getMaxFerryDistanceOutsideBoundingAreaMeters());
      assertFalse(part.isPersistDiagnostics());
    }
  }

  /**
   * The day stacked on the feed in the list of services files reaches the services settings, which read the feed the
   * first file gives ("The day stacked on the feed")
   */
  @Test
  public void dayStackedOnTheFeed() throws IOException {
    writeFile("run/feed.yaml", READER_HEADER + "inputSource: sydney_gtfs.zip\n");
    writeFile("run/monday.yaml", READER_HEADER + "services:\n  dayOfWeek: MONDAY\n");
    var file = writeFile("run/gtfs.yaml",
        READER_HEADER + "intermodal:\n  services: [feed.yaml, monday.yaml]\n  zoning: feed.yaml\n");
    var settings =
        GtfsIntermodalReaderSettings.createFromYaml(List.of(SettingsSource.ofFile(file)));
    assertEquals(DayOfWeek.MONDAY, settings.getServiceSettings().getDayOfWeek());
    assertEquals(tempDir.resolve("run/sydney_gtfs.zip").toUri().toURL(),
        settings.getServiceSettings().getInputSource());
  }

  /**
   * The feed and the country at the top level of the intermodal file reach the services and the stops settings alike,
   * with no intermodal section ("Feed at the top of the intermodal file"); a second intermodal file gives the day
   * inline for the services ("The day given inline")
   */
  @Test
  public void feedAtTheTopOfTheIntermodalFileAndTheDayInline() throws IOException {
    var file = writeFile("run/gtfs.yaml", READER_HEADER + "inputSource: sydney_gtfs.zip\ncountry: Australia\n");
    var monday = writeFile("run/monday.yaml", READER_HEADER + "intermodal:\n  services:\n    dayOfWeek: MONDAY\n");
    var settings = GtfsIntermodalReaderSettings.createFromYaml(
        List.of(SettingsSource.ofFile(file), SettingsSource.ofFile(monday)));
    for (var part : List.of(settings.getServiceSettings(), settings.getZoningSettings())) {
      assertEquals(tempDir.resolve("run/sydney_gtfs.zip").toUri().toURL(), part.getInputSource());
      assertEquals(CountryNames.AUSTRALIA, part.getCountryName());
    }
    assertEquals(DayOfWeek.MONDAY, settings.getServiceSettings().getDayOfWeek());
  }

  /**
   * The route type choice is taken by the constructor, so it applies before the route types: the original route types
   * map no extended route type; without it, the extended route types are mapped too
   */
  @Test
  public void routeTypeChoiceFromAFile() {
    var original = intermodalSettingsOf("routeTypeChoice: ORIGINAL\n");
    for (var part : List.of(original.getServiceSettings(), original.getZoningSettings())) {
      assertEquals(RouteTypeChoice.ORIGINAL, part.getRouteTypeChoice());
      assertTrue(part.isGtfsModeActivated(RouteType.BUS));
      assertFalse(part.isGtfsModeActivated(RouteType.BUS_SERVICE));
    }
    var extended = intermodalSettingsOf("intermodal: {}\n");
    assertEquals(RouteTypeChoice.EXTENDED, extended.getServiceSettings().getRouteTypeChoice());
    assertTrue(extended.getServiceSettings().isGtfsModeActivated(RouteType.BUS_SERVICE));
  }

  /**
   * The route type choice given again in a file the intermodal file names, for the services or the stops settings, is
   * accepted when the same, and is one problem, found in that file, when another
   */
  @Test
  public void routeTypeChoiceRepeatedInANamedFile() throws IOException {
    writeFile("same/feed.yaml", READER_HEADER + "routeTypeChoice: ORIGINAL\n");
    var same = GtfsIntermodalReaderSettings.createFromYaml(List.of(SettingsSource.ofFile(
        writeFile("same/gtfs.yaml", READER_HEADER + "routeTypeChoice: ORIGINAL\n" +
            "intermodal:\n  services: feed.yaml\n  zoning: feed.yaml\n"))));
    assertEquals(RouteTypeChoice.ORIGINAL, same.getServiceSettings().getRouteTypeChoice());
    assertEquals(RouteTypeChoice.ORIGINAL, same.getZoningSettings().getRouteTypeChoice());

    var other = writeFile("other/feed.yaml", READER_HEADER + "routeTypeChoice: EXTENDED\n");
    var namingOther = writeFile("other/gtfs.yaml",
        READER_HEADER + "routeTypeChoice: ORIGINAL\nintermodal:\n  services: feed.yaml\n");
    var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.VALUE_REFUSED,
        () -> GtfsIntermodalReaderSettings.createFromYaml(
            List.of(SettingsSource.ofFile(namingOther))));
    assertEquals(SettingsSource.ofFile(other).getDescription(), problem.getSource());
  }

  /** A route type choice that is neither ORIGINAL nor EXTENDED is one problem, of that key */
  @Test
  public void routeTypeChoiceThatIsNoChoiceRefused() {
    var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.UNKNOWN_ENUM_VALUE,
        () -> intermodalSettingsOf("routeTypeChoice: ORIGINALS\n"));
    assertEquals("routeTypeChoice", problem.getSubject());
  }

  /** The route types are replaced, added to and removed from, by the services and the stops settings alike */
  @Test
  public void routeTypesReplacedAddedToAndRemovedFrom() {
    var replacedThenAdded = "routeTypes: [BUS]\nrouteTypes+: [RAIL]\n";
    assertEquals(Set.of(RouteType.RAIL, RouteType.BUS), servicesSettingsOf(replacedThenAdded).getActivatedGtfsModes());
    assertEquals(Set.of(RouteType.RAIL, RouteType.BUS),
        GtfsZoningReaderSettings.createFromYaml(sourcesOf(replacedThenAdded)).getActivatedGtfsModes());

    var defaultsWithoutBuses = new TreeSet<>(new GtfsServicesReaderSettings().getActivatedGtfsModes());
    defaultsWithoutBuses.remove(RouteType.BUS);
    assertEquals(defaultsWithoutBuses, servicesSettingsOf("routeTypes-: [BUS]\n").getActivatedGtfsModes());
  }

  /** A route type no PLANit mode is mapped to is refused, from a file and from code, and so is no route type */
  @Test
  public void routeTypeWithoutAModeRefused() {
    var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.VALUE_REFUSED,
        () -> servicesSettingsOf("routeTypes+: [AERIAL]\n"));
    assertEquals("routeTypes+[0]", problem.getSubject());

    var settings = new GtfsServicesReaderSettings();
    assertThrows(IllegalArgumentException.class, () -> settings.activateGtfsMode(RouteType.AERIAL));
    assertThrows(IllegalArgumentException.class, () -> settings.deactivateGtfsMode(null));
  }

  /** A time period starting when one given before starts replaces it */
  @Test
  public void timePeriodStartingAtTheSameTimeReplaced() {
    var settings = servicesSettingsOf("services:\n  timePeriodFilters: {\"06:00\": \"09:59:59\"}\n",
        "services:\n  timePeriodFilters: {\"06:00\": \"08:00\"}\n");
    assertEquals(Map.of(LocalTime.of(6, 0), LocalTime.of(8, 0)), settings.getTimePeriodFilters());
  }

  /**
   * A time period overlapping another, enclosing another, or ending before it starts is refused, from a file and from
   * code
   */
  @Test
  public void timePeriodOverlappingAnotherRefused() {
    for (var periods : List.of("{\"06:00\": \"09:59:59\", \"09:00\": \"11:00\"}",
        "{\"07:00\": \"08:00\", \"06:00\": \"10:00\"}", "{\"10:00\": \"09:00\"}")) {
      var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.VALUE_REFUSED,
          () -> servicesSettingsOf("services:\n  timePeriodFilters: " + periods + "\n"));
      assertTrue(problem.getSubject().startsWith("services.timePeriodFilters"), periods);
    }

    var settings = new GtfsServicesReaderSettings();
    settings.addTimePeriodFilter(LocalTime.of(6, 0), LocalTime.of(9, 59, 59));
    assertThrows(IllegalArgumentException.class,
        () -> settings.addTimePeriodFilter(LocalTime.of(5, 0), LocalTime.of(11, 0)));
  }

  /**
   * The routes of the three route lists are read by their short name, long name or both, with the reason where one is
   * given; a name left out matches any, and an entry giving neither name is refused
   */
  @Test
  public void routesByShortNameLongNameOrBoth() {
    var services = servicesSettingsOf("services:\n" +
        "  gtfsRoutesExcluded:\n" +
        "    - {shortName: \"431\"}\n" +
        "    - {value: {longName: \"Melbourne - Echuca/Moama Via Bendigo or Heathcote\"}, reason: outside the area}\n" +
        "  gtfsRoutesIncludedOnly: [{shortName: 11CN, longName: \"Gosford, then Tuggerah, Wyong\"}]\n" +
        "  logGtfsRoutes: [{shortName: 438X}]\n");
    assertFalse(services.isGtfsRouteIncluded("431", "City Martin Place to Glebe Point"));
    assertFalse(services.isGtfsRouteIncluded("431", "Tamworth to North Tamworth via Tamworth Hospital (Loop Service)"));
    assertEquals("outside the area",
        services.findGtfsRouteExclusion(null, "Melbourne - Echuca/Moama Via Bendigo or Heathcote").getReason());
    assertTrue(services.isGtfsRouteIncluded("11CN", "Gosford, then Tuggerah, Wyong"));
    assertFalse(services.isGtfsRouteIncluded("11CN", "Gosford"));
    assertTrue(services.isActivatedLoggingForGtfsRoute("438X", "City Martin Place to Abbotsford"));

    var problem = SettingsYamlAssertionUtils.assertThrowsOneSettingsProblem(SettingsProblemKind.VALUE_REFUSED,
        () -> servicesSettingsOf("services:\n  gtfsRoutesExcluded: [{}]\n"));
    assertTrue(problem.getSubject().startsWith("services.gtfsRoutesExcluded"), problem.getSubject());
  }

  /**
   * The corrections by GTFS stop id are read with their reasons, and the transfer zones of a stop given again under the
   * same kind of id keep only those given last
   */
  @Test
  public void correctionsByStopIdWithReasons() {
    var zoning = GtfsZoningReaderSettings.createFromYaml(sourcesOf("zoning:\n" +
        "  gtfsStopsExcludedFromParsing:\n" +
        "    - {value: \"201142\", reason: near the bounding box}\n" +
        "  transferZonesOfGtfsStopOverrides:\n" +
        "    EXTERNAL_ID:\n" +
        "      \"200059\": {value: [\"1\"], reason: Museum of Sydney}\n" +
        "  linkOfGtfsStopOverrides:\n" +
        "    EXTERNAL_ID: {\"200018\": \"150290323\"}\n" +
        "  locationOfGtfsStopOverrides:\n" +
        "    a1: {value: {latitude: -33.86, longitude: 151.21}, reason: moved off the road}\n" +
        "  gtfsStopsWithoutJointTransferZoneMapping: [\"200081\"]\n" +
        "  gtfsStopsWithNewTransferZone:\n" +
        "    - {value: \"2000232\", reason: would be matched to the wrong stand}\n",
        "zoning:\n  transferZonesOfGtfsStopOverrides:\n    EXTERNAL_ID: {\"200059\": [\"3814704459\"]}\n"));

    assertTrue(zoning.isExcludedGtfsStop("201142"));
    assertEquals(UserOverride.of("201142", "near the bounding box"),
        zoning.getGtfsStopsExcludedFromParsing().get("201142"));
    assertEquals(List.of(Pair.of("3814704459", IdMapperType.EXTERNAL_ID)),
        List.copyOf(zoning.getOverwrittenGtfsStopTransferZoneMapping("200059")));
    assertEquals(UserOverride.of(List.of("3814704459")),
        zoning.getTransferZonesOfGtfsStopOverrides().get(IdMapperType.EXTERNAL_ID).get("200059"));
    assertEquals(Pair.of("150290323", IdMapperType.EXTERNAL_ID), zoning.getOverwrittenGtfsStopToLinkMapping("200018"));
    assertEquals(new Coordinate(151.21, -33.86), zoning.getOverwrittenGtfsStopLocation("a1"));
    assertEquals("moved off the road", zoning.getLocationOfGtfsStopOverrides().get("a1").getReason());
    assertTrue(zoning.isDisallowGtfsStopToTransferZoneJointMapping("200081"));
    assertTrue(zoning.isForceCreateNewTransferZoneForGtfsStop("2000232"));
    assertEquals("would be matched to the wrong stand",
        zoning.getGtfsStopsWithNewTransferZone().get("2000232").getReason());
  }

  /** No stop id is refused by the corrections in code, and no id by the lists of what is logged */
  @Test
  public void noStopIdRefused() {
    var zoning = new GtfsIntermodalReaderSettings().getZoningSettings();
    assertThrows(IllegalArgumentException.class, () -> zoning.excludeGtfsStopById(null));
    assertThrows(IllegalArgumentException.class, () -> zoning.forceCreateNewTransferZoneForGtfsStops((String) null));
    assertThrows(IllegalArgumentException.class, () -> zoning.addLogGtfsStopToLinkMapping((String) null));
    assertThrows(IllegalArgumentException.class, () -> zoning.activateExtendedLoggingForGtfsZone(null));

    var services = new GtfsIntermodalReaderSettings().getServiceSettings();
    assertThrows(IllegalArgumentException.class, () -> services.addLogGtfsStopRoute(null));
    assertThrows(IllegalArgumentException.class, () -> services.activateLoggingForGtfsRoute(null, null));
  }

  /**
   * The diagnostics folder is read against the folder of the settings file; without it, the diagnostics are written
   * to gtfs_diagnostics in the working folder
   */
  @Test
  public void diagnosticsFolderReadAgainstTheSettingsFile() throws IOException {
    var file = writeFile("run/gtfs.yaml", READER_HEADER + "diagnosticsOutputDirectory: diagnostics\n");
    var settings =
        GtfsServicesReaderSettings.createFromYaml(List.of(SettingsSource.ofFile(file)));
    assertEquals(tempDir.resolve("run/diagnostics").normalize().toString(), settings.getDiagnosticsOutputDirectory());

    var withoutFolder = new GtfsServicesReaderSettings();
    assertNull(withoutFolder.getDiagnosticsOutputDirectory());
    assertEquals("gtfs_diagnostics", withoutFolder.getDiagnosticsOutputDirectoryOrDefault());
  }

  /** Intermodal reader settings made with a country only hold no input source, rather than the working folder */
  @Test
  public void settingsMadeWithACountryOnlyHoldNoInputSource() {
    assertNull(new GtfsIntermodalReaderSettings(CountryNames.AUSTRALIA).getInputSource());
  }
}
