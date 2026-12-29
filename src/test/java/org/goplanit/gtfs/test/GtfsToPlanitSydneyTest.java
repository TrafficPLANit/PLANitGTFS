package org.goplanit.gtfs.test;

import org.goplanit.gtfs.converter.diagnostics.GtfsEntityScope;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeDimension;
import org.goplanit.gtfs.converter.intermodal.GtfsIntermodalReaderFactory;
import org.goplanit.gtfs.converter.intermodal.GtfsIntermodalReaderSettings;
import org.goplanit.gtfs.converter.service.GtfsServicesReader;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderFactory;
import org.goplanit.gtfs.enums.GtfsObjectType;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.gtfs.util.test.SydneyGtfsServicesSettingsUtils;
import org.goplanit.gtfs.util.test.SydneyGtfsZoningSettingsUtils;
import org.goplanit.io.converter.intermodal.*;
import org.goplanit.io.test.PlanitAssertionUtils;
import org.goplanit.logging.Logging;
import org.goplanit.network.MacroscopicNetwork;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.id.IdGenerator;
import org.goplanit.utils.locale.CountryNames;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.misc.Quadruple;
import org.goplanit.utils.misc.UrlUtils;
import org.goplanit.utils.mode.Modes;
import org.goplanit.utils.settings.SettingsSource;
import org.goplanit.zoning.Zoning;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static org.goplanit.utils.mode.PredefinedModeType.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Unit tests for Gtfs's API basic functionality. The PLANit reference network and zoning are expected to match the
 * results produced in the PLANitOSM repo (Sydney:
 * src/test/resources/planit/sydney/osm_intermodal_no_services_access_egress_attach), so they can easily be updated
 * 
 * @author markr
 *
 */
public class GtfsToPlanitSydneyTest {

  private static Logger LOGGER;

  private static final String PLANIT_INPUT_PATH =
      Path.of("src", "test", "resources", "planit", "sydney").toAbsolutePath().toString();

  /**
   * the GTFS intermodal reader settings of the greater Sydney feed, next to it, naming the files of the services and
   * stops settings, as the case made in code sets them
   */
  private static final Path GTFS_NSW_SETTINGS_FILE =
      Path.of("src", "test", "resources", "GTFS", "NSW", "gtfs_reader.yaml").toAbsolutePath();

  /**
   * The greater Sydney feed as a local path, for the services reader made from a path
   *
   * @return the absolute path of the feed
   */
  private static String findGtfsNswNoShapesPath() {
    return UrlUtils.asLocalPath(UrlUtils.createFromLocalPathOrResource(GTFS_NSW_NO_SHAPES)).toAbsolutePath().toString();
  }

  /**
   * Check what the intermodal reader read from the greater Sydney feed on the PLANit network with pre-existing
   * transfer zones, on Thursday from 6:00 to 9:59:59, the Sydney corrections applied
   *
   * @param result of the read: network, zoning, service network and routed services
   */
  private static void assertSydneyWithPreExistingTransferZones(
      Quadruple<MacroscopicNetwork, Zoning, ServiceNetwork, RoutedServices> result) {
    var parsedNetwork = result.first();
    var parsedZoning = result.second();
    var serviceNetwork = result.third();
    var routedServices = result.fourth();

    assertEquals(parsedNetwork.getTransportLayers().size(),1);
    assertEquals(1316, parsedNetwork.getTransportLayers().getFirst().getLinks().size()); // was 1279
    assertEquals(1111, parsedNetwork.getTransportLayers().getFirst().getNodes().size()); // was 1074
    assertEquals(2354, parsedNetwork.getTransportLayers().getFirst().getLinkSegments().size()); // was 2369, then 2433
    assertEquals(42, parsedNetwork.getTransportLayers().getFirst().getLinkSegmentTypes().size()); // was 52
    IntersectionAssertions.assertIntersectionsKeptAndConsistent(
        IntersectionAssertions.countIntersections(macroscopicNetwork), parsedNetwork);

    assertEquals(0, parsedZoning.getOdZones().size());
    // was 142, then 102 while the bounding area was enforced when creating transfer zones but not when fusing with
    // pre-existing ones, letting a GTFS stop outside the area keep a pre-existing zone alive, then 101 while York
    // Street at the QVB (motor_vehicle=no, psv=yes) was closed to buses, leaving its stands A and B without a zone,
    // then 103 until a zone no vehicle stops at, kept by its walking access only, counted as dangling
    assertEquals(89, parsedZoning.getTransferZones().size());
    assertEquals(0, parsedZoning.getOdConnectoids().size());
    // was 191 at one point (probably consolidated), then 128, then 129 until rail stops took their access node from the
    // routes through them, among the transfer zones near them, sharing connectoids, then 126 until the connectoids of
    // zones no vehicle stops at went with them
    assertEquals(119, parsedZoning.getTransferConnectoids().size());

    assertEquals(serviceNetwork.getTransportLayers().size(),1);
    // was 100, 98, 97, then 97 until Town Hall P3 to Wynyard P4 found a path, its stops' access nodes chosen by the
    // routes through them among the transfer zones near them
    assertEquals(99, serviceNetwork.getTransportLayers().getFirst().getServiceNodes().size());

    /* service nodes correspond to stops which are mostly situated uniquely depending on the side of the road/track,
     * so most legs have one leg segment. A stop served in both directions, between the same two stops, gives a leg with
     * a leg segment each way */
    assertEquals(90, serviceNetwork.getTransportLayers().getFirst().getLegSegments().size()); //was 88, 86, 82, 83, then 84 while a trip from one stop to another took the leg segment the other way where one existed
    assertEquals(84, serviceNetwork.getTransportLayers().getFirst().getLegs().size()); // was 88, 86, 82, 83

    assertEquals(routedServices.getLayers().size(),1);
    Modes modes = parsedNetwork.getModes();
    assertEquals(53, routedServices.getLayers().getFirst().getServicesByMode(modes.get(BUS)).size());
    assertEquals(2, routedServices.getLayers().getFirst().getServicesByMode(modes.get(LIGHTRAIL)).size());
    assertEquals(8, routedServices.getLayers().getFirst().getServicesByMode(modes.get(TRAIN)).size());
    assertEquals(0, routedServices.getLayers().getFirst().getServicesByMode(modes.get(SUBWAY)).size());
    // was 6, the GTFS stop of the additional ferry service lies outside the bounding area and therefore no longer
    // fuses with its pre-existing transfer zone
    assertEquals(5, routedServices.getLayers().getFirst().getServicesByMode(modes.get(FERRY)).size());
  }

  /** the PLANit files the case with pre-existing transfer zones writes are compared with */
  private final String PLANIT_REF_DIR = Path.of(
      PLANIT_INPUT_PATH,"reference").toAbsolutePath().toString();

  public static final Path RESOURCE_PATH = Path.of("src", "test", "resources");

  public static final Path GTFS_NSW_NO_SHAPES =
      Path.of(RESOURCE_PATH.toString(), "GTFS", "NSW", "greatersydneygtfsstaticnoshapes.zip");

  public static MacroscopicNetwork macroscopicNetwork;

  public static Zoning zoning;


  /**
   * Create the logger, and read the PLANit network and zoning the tests add services to, once for all tests
   */
  @BeforeAll
  public static void setUp() throws Exception {
    if (LOGGER == null) {
      LOGGER = Logging.createLogger(GtfsToPlanitSydneyTest.class);
    }

    LOGGER.setLevel(Level.SEVERE);

    /* parse PLANit intermodal network from disk to memory */
    PlanitIntermodalReader planitReader =
        PlanitIntermodalReaderFactory.create(new PlanitIntermodalReaderSettings(PLANIT_INPUT_PATH));
    var planitIntermodalNetworkTuple = planitReader.read();
    macroscopicNetwork = planitIntermodalNetworkTuple.first();
    zoning = planitIntermodalNetworkTuple.second();
    LOGGER.setLevel(Level.INFO);
  }

  /**
   * Close the logger and reset the ids once all tests ran
   */
  @AfterAll
  public static void tearDown() {
    Logging.closeLogger(LOGGER);
    IdGenerator.reset();
  }

  /** folder for the diagnostics of the cases made from settings files */
  @TempDir
  public Path tempDir;

  /**
   * Reset the ids before each test, so the ids a test writes do not depend on which tests ran before it, nor on the
   * network and zoning read for all tests
   */
  @BeforeEach
  public void before() {
    IdGenerator.reset();
  }

  /**
   * Test that attempts to extract PLANit routed services from GTFS data (no filtering based on
   * underlying networks/zoning, just collate all data for a given reference day
   */
  @Test
  public void testGtfsRoutedServicesReader() {

    try {
      //String GTFS_FILES_DIR = Path.of(ResourceUtils.getResourceUri(GTFS_NSW_NO_SHAPES)).toAbsolutePath().toString();
      var networkCopy = macroscopicNetwork.deepClone();
      GtfsServicesReader servicesReader = GtfsServicesReaderFactory.create(networkCopy, findGtfsNswNoShapesPath(),
          CountryNames.AUSTRALIA, DayOfWeek.THURSDAY, RouteTypeChoice.EXTENDED);

      /* own directory, this test writes no PLANit outputs to sit alongside */
      servicesReader.getSettings().setDiagnosticsOutputDirectory(
          Path.of(RESOURCE_PATH.toString(),"testcases","sydney","services_only").toAbsolutePath().toString());

      Pair<ServiceNetwork,RoutedServices> servicesPair = servicesReader.read();

      var serviceNetwork = servicesPair.first();
      var routedServices = servicesPair.second();
      assertEquals(serviceNetwork.getTransportLayers().size(),1);

      /* service nodes correspond to stops which are situated uniquely depending on the side of the road/track. Hence,
       * for now there is an equal number of legs and leg segments ad no bi-directional entries are identified */

      //todo: it is not manually verified the below numbers are correct, but if this fails, we at least know
      // something has changed in how we process the same underlying data and a conscious choice has to be made
      // whether this is better or not before changing the below results
      // was 58273, 92381 and 92381, Sydney Metro (route type 401) read since the route type corrections; leg segments
      // were 92405 while a trip from one stop to another took the leg segment the other way where one existed
      assertEquals(serviceNetwork.getTransportLayers().getFirst().getServiceNodes().size(),58299);
      assertEquals(serviceNetwork.getTransportLayers().getFirst().getLegSegments().size(),93760);
      assertEquals(serviceNetwork.getTransportLayers().getFirst().getLegs().size(),92405);

      var serviceLayer = routedServices.getLayers().getFirst();
      assertEquals(routedServices.getLayers().size(),1);
      assertEquals(serviceLayer.getServicesByMode(macroscopicNetwork.getModes().get(BUS)).size(),7903);
      assertEquals(serviceLayer.getServicesByMode(macroscopicNetwork.getModes().get(LIGHTRAIL)).size(),5);
      assertEquals(serviceLayer.getServicesByMode(macroscopicNetwork.getModes().get(TRAIN)).size(),39);
      // was 0, Sydney Metro (route type 401) read since the route type corrections
      assertEquals(serviceLayer.getServicesByMode(macroscopicNetwork.getModes().get(SUBWAY)).size(),1);
      assertEquals(serviceLayer.getServicesByMode(macroscopicNetwork.getModes().get(FERRY)).size(),23);

    } catch (Exception e) {
      LOGGER.severe(e.getMessage());
      e.printStackTrace();
      fail("testGtfsRoutedServicesReader");
    }

    System.gc();
  }

  /**
   * Test that attempts to extract PLANit routed services, service network and zoning from GTFS data given the
   * PLANit network exists, but it has no transfer zones yet,i.e., all transfer zones (stops) are to be based on the
   * GTFS data only.
   */
  @Test
  public void testGtfsIntermodalReaderIgnorePreExistingPlanitTransferZones() {

    try {
      //String GTFS_FILES_DIR = Path.of(ResourceUtils.getResourceUri(GTFS_NSW_NO_SHAPES)).toAbsolutePath().toString();
      var GTFS_FILES_DIR = GTFS_NSW_NO_SHAPES.toString();

      var copiedNetwork = macroscopicNetwork.deepClone();
      /* construct intermodal reader without pre-existing zoning */
      var gtfsIntermodalReader = GtfsIntermodalReaderFactory.create(
          GTFS_FILES_DIR, CountryNames.AUSTRALIA, DayOfWeek.THURSDAY, copiedNetwork, RouteTypeChoice.EXTENDED);

      /* 6-10 in the morning as time period filter */
      gtfsIntermodalReader.getSettings().getServiceSettings().addTimePeriodFilter(
          LocalTime.of(6,0,0),
          LocalTime.of(9, 59,59));

      // log mappings, useful for debugging if needed
      //gtfsIntermodalReader.getSettings().getZoningSettings().setLogMappedGtfsZones(true);
      //gtfsIntermodalReader.getSettings().getZoningSettings().setLogCreatedGtfsZones(true);

      /* own directory, this test writes no PLANit outputs to sit alongside */
      gtfsIntermodalReader.getSettings().setDiagnosticsOutputDirectory(
          Path.of(RESOURCE_PATH.toString(),"testcases","sydney","no_pre_existing_zones").toAbsolutePath().toString());

      SydneyGtfsZoningSettingsUtils.minimiseVerifiedWarnings(
          gtfsIntermodalReader.getSettings().getZoningSettings(), false);
      SydneyGtfsServicesSettingsUtils.minimiseVerifiedWarnings(
          gtfsIntermodalReader.getSettings().getServiceSettings());

      Quadruple<MacroscopicNetwork, Zoning, ServiceNetwork, RoutedServices> result =
          gtfsIntermodalReader.readWithServices();

      var network = result.first();
      var zoning = result.second();
      var serviceNetwork = result.third();
      var routedServices = result.fourth();

      assertEquals(1, network.getTransportLayers().size());
      assertEquals(1345, network.getTransportLayers().getFirst().getNumberOfLinks()); // was 1310
      assertEquals(1140, network.getTransportLayers().getFirst().getNumberOfNodes()); // was 1105
      assertEquals(2403, network.getTransportLayers().getFirst().getNumberOfLinkSegments()); // was 2431, then 2491
      assertEquals(44, network.getTransportLayers().getFirst().getNumberOfBannedTurns()); // was 56, see below
      // a turn that no mode banned by its restriction can make, e.g. from a cycleway onto a road, gets no ban

      assertEquals(0, zoning.getOdZones().size());
      // was 109, then 100, then 102 until a zone no vehicle stops at, kept by its walking access only, was dangling
      assertEquals(100, zoning.getTransferZones().size());
      assertEquals(0, zoning.getOdConnectoids().size());
      // was 177, 154, 152, 144, then 138 until the connectoids of zones no vehicle stops at went with them
      assertEquals(136, zoning.getTransferConnectoids().size());

      assertEquals(serviceNetwork.getTransportLayers().size(),1);
      assertEquals(serviceNetwork.getTransportLayers().getFirst().getServiceNodes().size(),99); // was 99, 97, 99, 97

      /* service nodes correspond to stops which are mostly situated uniquely depending on the side of the road/track,
       * so most legs have one leg segment. A stop served in both directions, between the same two stops, gives a leg
       * with a leg segment each way */
      assertEquals(serviceNetwork.getTransportLayers().getFirst().getLegSegments().size(),90); // was 84, 82, 84, 83, then 84 while a trip from one stop to another took the leg segment the other way where one existed
      assertEquals(serviceNetwork.getTransportLayers().getFirst().getLegs().size(),84); // was 84, then 82, 84, 83

      assertEquals(routedServices.getLayers().size(),1);
      Modes modes = macroscopicNetwork.getModes();
      assertEquals(routedServices.getLayers().getFirst().getServicesByMode(modes.get(BUS)).size(),53);
      assertEquals(routedServices.getLayers().getFirst().getServicesByMode(modes.get(LIGHTRAIL)).size(),2);
      assertEquals(routedServices.getLayers().getFirst().getServicesByMode(modes.get(TRAIN)).size(),8);
      assertEquals(routedServices.getLayers().getFirst().getServicesByMode(modes.get(SUBWAY)).size(),0);
      assertEquals(routedServices.getLayers().getFirst().getServicesByMode(modes.get(FERRY)).size(),5);

    } catch (Exception e) {
      LOGGER.severe(e.getMessage());
      e.printStackTrace();
      fail("testGtfsIntermodalReaderWithoutPreExistingPlanitTransferZones");
    }

    System.gc();
  }

  /**
   * Test that attempts to extract PLANit routed services, service network and zoning  from GTFS data given the PLANit
   * network already has existing transfer zones present that will be fused/merged when found in GTFS
   */
  @Test
  public void testGtfsIntermodalReaderWithPreExistingPlanitTransferZones() {

    try {
      var GTFS_FILES_DIR = GTFS_NSW_NO_SHAPES.toString();

      /* instead of using existing memory model for network and zoning, we use a PLANit intermodal reader to
      parse instead and let the GTFS reader perform the internal memory model construction */
      var planitReader = PlanitIntermodalReaderFactory.create(
          new PlanitIntermodalReaderSettings(PLANIT_INPUT_PATH));
      var gtfsSettings =  new GtfsIntermodalReaderSettings(
          GTFS_FILES_DIR, CountryNames.AUSTRALIA, RouteTypeChoice.EXTENDED);

      /* 6-10 in the morning as time period filter */
      gtfsSettings.getServiceSettings().setDayOfWeek(DayOfWeek.THURSDAY);
      gtfsSettings.getServiceSettings().addTimePeriodFilter(
          LocalTime.of(6,0,0),
          LocalTime.of(9, 59,59));

      final String PLANIT_OUTPUT_DIR =
          Path.of(RESOURCE_PATH.toString(),"testcases","sydney").toAbsolutePath().toString();

      var gtfsIntermodalReader = GtfsIntermodalReaderFactory.create(gtfsSettings, planitReader);

      /* log mappings, useful for debugging if needed */
//    gtfsIntermodalReader.getSettings().getZoningSettings().setLogMappedGtfsZones(true);
//    gtfsIntermodalReader.getSettings().getZoningSettings().setLogCreatedGtfsZones(true);

      /* alongside the PLANit outputs, so each test keeps its own diagnostics rather than overwriting a shared set */
      gtfsIntermodalReader.getSettings().setDiagnosticsOutputDirectory(PLANIT_OUTPUT_DIR);

      SydneyGtfsZoningSettingsUtils.minimiseVerifiedWarnings(
          gtfsIntermodalReader.getSettings().getZoningSettings(), true);
      SydneyGtfsServicesSettingsUtils.minimiseVerifiedWarnings(
          gtfsIntermodalReader.getSettings().getServiceSettings());

      var result = gtfsIntermodalReader.readWithServices();
      var parsedNetwork = result.first();
      var parsedZoning = result.second();
      var serviceNetwork = result.third();
      var routedServices = result.fourth();

      /* PLANit intermodal writer --> to supply file based outputs if needed (example) */
      PlanitIntermodalWriter planitIntermodalWriter = PlanitIntermodalWriterFactory.create();
      planitIntermodalWriter.getSettings().setCountry(gtfsIntermodalReader.getSettings().getCountryName());
      planitIntermodalWriter.getSettings().setOutputDirectory(PLANIT_OUTPUT_DIR);
      planitIntermodalWriter.writeWithServices(parsedNetwork, parsedZoning, serviceNetwork, routedServices);

      assertSydneyWithPreExistingTransferZones(result);

      /* the report is a product of the run as much as the network is, and a figure that is merely wrong reads as a
       * number rather than as a failure unless something asserts otherwise */
      GtfsDiagnosticsAssertions.assertConsistent(gtfsIntermodalReader.getRawGtfsEntityDiagnostics());
      GtfsDiagnosticsAssertions.assertSummaryFilesSimilar(
          PLANIT_OUTPUT_DIR, PLANIT_REF_DIR, "gtfs_coverage_summary.csv");
      GtfsDiagnosticsAssertions.assertSummaryFilesSimilar(
          PLANIT_OUTPUT_DIR, PLANIT_REF_DIR, "gtfs_issue_summary.csv");

      PlanitAssertionUtils.assertNetworkFilesSimilar(PLANIT_OUTPUT_DIR, PLANIT_REF_DIR);
      PlanitAssertionUtils.assertZoningFilesSimilar(PLANIT_OUTPUT_DIR, PLANIT_REF_DIR);
      PlanitAssertionUtils.assertServiceNetworkFilesSimilar(PLANIT_OUTPUT_DIR, PLANIT_REF_DIR);
      PlanitAssertionUtils.assertRoutedServicesFilesSimilar(PLANIT_OUTPUT_DIR, PLANIT_REF_DIR);

    } catch (Exception e) {
      LOGGER.severe(e.getMessage());
      e.printStackTrace();
      fail("testGtfsIntermodalReaderWithPreExistingPlanitTransferZones");
    }

    System.gc();
  }

  /**
   * The intermodal reader on the PLANit network with pre-existing transfer zones, its settings made from the settings
   * file next to the feed and the Sydney corrections applied in code, reads what the reader made in code reads
   */
  @Test
  public void testGtfsIntermodalReaderFromSettingsFile() {
    var planitReader = PlanitIntermodalReaderFactory.create(new PlanitIntermodalReaderSettings(PLANIT_INPUT_PATH));
    var gtfsSettings = GtfsIntermodalReaderSettings.createFromYaml(
        List.of(SettingsSource.ofFile(GTFS_NSW_SETTINGS_FILE)));
    /* own directory, so the diagnostics of the case made in code are not written over */
    gtfsSettings.setDiagnosticsOutputDirectory(tempDir.toString());
    SydneyGtfsZoningSettingsUtils.minimiseVerifiedWarnings(gtfsSettings.getZoningSettings(), true);
    SydneyGtfsServicesSettingsUtils.minimiseVerifiedWarnings(gtfsSettings.getServiceSettings());

    assertSydneyWithPreExistingTransferZones(
        GtfsIntermodalReaderFactory.create(gtfsSettings, planitReader).readWithServices());
    System.gc();
  }

  /**
   * A correction mapping a GTFS stop to a transfer zone the zoning does not hold is recorded as not found, the record
   * holding the reason the correction gives
   */
  @Test
  public void testGtfsCorrectionNotFoundRecordedWithItsReason() throws IOException {
    Files.writeString(tempDir.resolve("zoning_correction.yaml"), "planitGtfsReaderSettings: 1\n" +
        "zoning:\n  transferZonesOfGtfsStopOverrides:\n    EXTERNAL_ID:\n" +
        "      \"200059\": {value: [\"1\"], reason: no such transfer zone}\n");
    var correction = Files.writeString(tempDir.resolve("correction.yaml"),
        "planitGtfsReaderSettings: 1\nintermodal:\n  zoning: zoning_correction.yaml\n");
    var planitReader = PlanitIntermodalReaderFactory.create(new PlanitIntermodalReaderSettings(PLANIT_INPUT_PATH));
    var gtfsSettings = GtfsIntermodalReaderSettings.createFromYaml(
        List.of(SettingsSource.ofFile(GTFS_NSW_SETTINGS_FILE), SettingsSource.ofFile(correction)));
    gtfsSettings.setDiagnosticsOutputDirectory(tempDir.toString());
    GtfsIntermodalReaderFactory.create(gtfsSettings, planitReader).readWithServices();

    var notFoundRecords = Files.readAllLines(tempDir.resolve("gtfs_issues.csv")).stream()
        .filter(line -> line.contains("STOP_OVERWRITTEN_TRANSFER_ZONE_NOT_FOUND")).collect(Collectors.toList());
    assertEquals(1, notFoundRecords.size());
    assertTrue(notFoundRecords.get(0).contains("no such transfer zone"), notFoundRecords.get(0));
    System.gc();
  }

  /**
   * Without partial trips, a trip departing before the time period and stopping within it is not read: GTFS trip
   * 1213897 departs at 5:35 and reaches 6:00 on its way, so the case with pre-existing transfer zones, reading partial
   * trips as by default, reads it from that stop on. Not read, it is settled as outside the time period
   */
  @Test
  public void testGtfsTripDepartingBeforeTimePeriodNotReadWithoutPartialTrips() {
    GtfsServicesReader servicesReader = GtfsServicesReaderFactory.create(macroscopicNetwork.deepClone(),
        findGtfsNswNoShapesPath(), CountryNames.AUSTRALIA, DayOfWeek.THURSDAY, RouteTypeChoice.EXTENDED);
    var settings = servicesReader.getSettings();
    settings.addTimePeriodFilter(LocalTime.of(6, 0, 0), LocalTime.of(9, 59, 59));
    settings.setIncludePartialGtfsTripsIfStopsInTimePeriod(false);
    settings.setDiagnosticsOutputDirectory(tempDir.toString());
    servicesReader.read();

    assertEquals(GtfsEntityScope.OUT, servicesReader.getRawGtfsEntityDiagnostics().getSettledScope(
        GtfsObjectType.TRIP, GtfsScopeDimension.TEMPORAL, "1213897"));
    System.gc();
  }
}
