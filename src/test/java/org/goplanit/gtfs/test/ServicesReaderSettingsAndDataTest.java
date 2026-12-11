package org.goplanit.gtfs.test;

import org.goplanit.gtfs.converter.service.GtfsServicesHandlerProfiler;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.converter.service.handler.GtfsPlanitFileHandlerRoutes;
import org.goplanit.gtfs.converter.service.handler.GtfsPlanitFileHandlerStopTimes;
import org.goplanit.gtfs.converter.service.handler.GtfsPlanitFileHandlerTrips;
import org.goplanit.gtfs.converter.service.handler.GtfsServicesHandlerData;
import org.goplanit.gtfs.entity.GtfsCalendar;
import org.goplanit.gtfs.entity.GtfsRoute;
import org.goplanit.gtfs.entity.GtfsStopTime;
import org.goplanit.gtfs.entity.GtfsTrip;
import org.goplanit.gtfs.enums.GtfsKeyType;
import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.logging.Logging;
import org.goplanit.network.MacroscopicNetwork;
import org.goplanit.network.MacroscopicNetworkLayerConfigurator;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.id.IdGenerator;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.mode.PredefinedModeType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Envelope;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Test services reader settings
 */
public class ServicesReaderSettingsAndDataTest {

  /** the logger, giving the log output PLANit's format */
  private static Logger LOGGER = null;

  /**
   * Create a GTFS route
   *
   * @param gtfsRouteId of the route
   * @param routeType of the route, as given in the feed
   * @param shortName of the route, null for none
   * @param longName of the route, null for none
   * @return created route
   */
  private static GtfsRoute createGtfsRoute(String gtfsRouteId, String routeType, String shortName, String longName){
    var gtfsRoute = new GtfsRoute();
    gtfsRoute.put(GtfsKeyType.ROUTE_ID, gtfsRouteId);
    gtfsRoute.put(GtfsKeyType.ROUTE_TYPE, routeType);
    gtfsRoute.put(GtfsKeyType.ROUTE_SHORT_NAME, shortName);
    gtfsRoute.put(GtfsKeyType.ROUTE_LONG_NAME, longName);
    return gtfsRoute;
  }

  /**
   * Create a GTFS calendar running every day of the week
   *
   * @param serviceId of the calendar
   * @return created calendar
   */
  private static GtfsCalendar createGtfsCalendarRunningEveryDay(String serviceId){
    var gtfsCalendar = new GtfsCalendar();
    gtfsCalendar.put(GtfsKeyType.SERVICE_ID, serviceId);
    List.of(GtfsKeyType.MONDAY, GtfsKeyType.TUESDAY, GtfsKeyType.WEDNESDAY, GtfsKeyType.THURSDAY, GtfsKeyType.FRIDAY,
        GtfsKeyType.SATURDAY, GtfsKeyType.SUNDAY).forEach(day -> gtfsCalendar.put(day, "1"));
    return gtfsCalendar;
  }

  /**
   * Create a GTFS trip
   *
   * @param gtfsTripId of the trip
   * @param gtfsRouteId of its route
   * @param serviceId of its calendar
   * @return created trip
   */
  private static GtfsTrip createGtfsTrip(String gtfsTripId, String gtfsRouteId, String serviceId){
    var gtfsTrip = new GtfsTrip();
    gtfsTrip.put(GtfsKeyType.TRIP_ID, gtfsTripId);
    gtfsTrip.put(GtfsKeyType.ROUTE_ID, gtfsRouteId);
    gtfsTrip.put(GtfsKeyType.SERVICE_ID, serviceId);
    return gtfsTrip;
  }

  /**
   * Create a GTFS stop time arriving and departing at the same time
   *
   * @param gtfsTripId of its trip
   * @param gtfsStopId of its stop
   * @param time of arrival and departure, as hh:mm:ss
   * @param stopSequence of the stop time within its trip
   * @return created stop time
   */
  private static GtfsStopTime createGtfsStopTime(String gtfsTripId, String gtfsStopId, String time, int stopSequence){
    var gtfsStopTime = new GtfsStopTime();
    gtfsStopTime.put(GtfsKeyType.TRIP_ID, gtfsTripId);
    gtfsStopTime.put(GtfsKeyType.STOP_ID, gtfsStopId);
    gtfsStopTime.put(GtfsKeyType.ARRIVAL_TIME, time);
    gtfsStopTime.put(GtfsKeyType.DEPARTURE_TIME, time);
    gtfsStopTime.put(GtfsKeyType.STOP_SEQUENCE, String.valueOf(stopSequence));
    return gtfsStopTime;
  }

  /** the settings tested, made new for each test */
  private GtfsServicesReaderSettings settings;

  /** the handler data made from the settings */
  private GtfsServicesHandlerData data;

  /** the network the services are added to */
  private MacroscopicNetwork parentNetwork;

  /** the service network the services go on */
  private ServiceNetwork serviceNetwork;

  /** the routed services read */
  private RoutedServices routedServices;

  /** Give the service network a layer for each layer of the parent network, and each a routed services layer */
  private void registerServiceAndRoutedServicesLayers(){
    parentNetwork.getTransportLayers().forEach(
        parentLayer -> serviceNetwork.getTransportLayers().getFactory().registerNew(parentLayer));
    serviceNetwork.getTransportLayers().forEach(
        layer -> routedServices.getLayers().getFactory().registerNew(layer));
  }

  /**
   * Create the logger once for all tests of the class
   *
   * @throws Exception when the log file cannot be opened
   */
  @BeforeAll
  public static void setUp() throws Exception {
    if (LOGGER == null) {
      LOGGER = Logging.createLogger(ServicesReaderSettingsAndDataTest.class);
    }
  }

  /** Close the logger after all tests of the class */
  @AfterAll
  public static void tearDown() {
    Logging.closeLogger(LOGGER);
  }

  /** the folder the diagnostics are persisted to */
  @TempDir
  public Path tempDir;

  /**
   * A parent network with bus and train on one layer, with the settings, service network and routed services the
   * tests use
   */
  @BeforeEach
  public void before(){

    /* parent network with modes train and bus on single layer */
    parentNetwork = new MacroscopicNetwork(IdGenerator.createIdGroupingToken("testToken"));
    parentNetwork.getModes().getFactory().registerNew(PredefinedModeType.BUS);
    parentNetwork.getModes().getFactory().registerNew(PredefinedModeType.TRAIN);
    parentNetwork.createAndRegisterLayers(
        MacroscopicNetworkLayerConfigurator.createAllInOneConfiguration(parentNetwork.getModes()));
    settings  = new GtfsServicesReaderSettings("InputSource", "country", RouteTypeChoice.ORIGINAL);

    serviceNetwork = new ServiceNetwork(parentNetwork.getIdGroupingToken(), parentNetwork);
    routedServices = new RoutedServices(parentNetwork.getIdGroupingToken(), serviceNetwork);
  }

  /**
   * Each route type maps to its primary PLANit mode, the network's own where it has the mode and a new one otherwise,
   * and a route type left out by the settings maps to none
   */
  @Test
  public void settingsTest() {
    data = new GtfsServicesHandlerData(settings, serviceNetwork, routedServices, new GtfsServicesHandlerProfiler());

    /* mapping for already present modes */
    assertEquals(data.getPrimaryPlanitModeIfActivated(RouteType.BUS),
        parentNetwork.getModes().get((PredefinedModeType.BUS)));
    assertEquals(data.getPrimaryPlanitModeIfActivated(RouteType.TROLLEY_BUS),
        parentNetwork.getModes().get((PredefinedModeType.BUS)));
    assertEquals(data.getPrimaryPlanitModeIfActivated(RouteType.RAIL),
        parentNetwork.getModes().get((PredefinedModeType.TRAIN)));

    /* other mappings should have been added as well */
    assertEquals(data.getPrimaryPlanitModeIfActivated(RouteType.SUBWAY_METRO),
        parentNetwork.getModes().get((PredefinedModeType.SUBWAY)));

    /* remove all mappings except one */
    settings.deactivateAllModesExcept(List.of(RouteType.BUS,RouteType.TROLLEY_BUS));
    data = new GtfsServicesHandlerData(settings, serviceNetwork, routedServices, new GtfsServicesHandlerProfiler());

    assertEquals(data.getPrimaryPlanitModeIfActivated(RouteType.BUS),
        parentNetwork.getModes().get((PredefinedModeType.BUS)));
    assertEquals(data.getPrimaryPlanitModeIfActivated(RouteType.TROLLEY_BUS),
        parentNetwork.getModes().get((PredefinedModeType.BUS)));
    assert(data.getPrimaryPlanitModeIfActivated(RouteType.RAIL)==null);
    assert(data.getPrimaryPlanitModeIfActivated(RouteType.SUBWAY_METRO)==null);

  }

  /**
   * The day of the week and the time period filters set are the ones the settings return
   */
  @Test
  public void timePeriodSettingsTest(){

    /* time period filters */
    assertFalse(settings.hasTimePeriodFilters());

    settings.setDayOfWeek(DayOfWeek.TUESDAY);
    assertEquals(settings.getDayOfWeek(), DayOfWeek.TUESDAY);

    settings.addTimePeriodFilter(LocalTime.of(6,0,0), LocalTime.of(9,0,0));

    assertTrue(settings.hasTimePeriodFilters());

    var pmPeriod = Pair.of(LocalTime.of(17,0,0), LocalTime.of(19,0,0));
    settings.addTimePeriodFilter(pmPeriod.first(), pmPeriod.second());

    assertEquals(settings.getTimePeriodFilters().size(), 2);

    /* the same period again replaces itself, as a period starting at the same time does */
    settings.addTimePeriodFilter(pmPeriod.first(), pmPeriod.second());
    assertEquals(settings.getTimePeriodFilters().size(), 2);
    assertEquals(pmPeriod.second(), settings.getTimePeriodFilters().get(pmPeriod.first()));

  }

  /**
   * A route is left out by its short name, long name or both, and its routed service takes the short name as its name,
   * none when the route has none, and the long name as its name description; the two joined by a comma, the long name
   * in double quotes and null in place of a missing name, give the label a writer needing one name uses. Of the two bus
   * routes 431 of the Sydney feed (route type 700 there), only the one given by both names is left out; a rail route of
   * the Melbourne feed, which has no short name, is left out by its long name alone, and Sydney's bus route 11CN (route
   * type 714 there) by its short name alone; a route with neither name, the Melbourne rail route with its long name
   * removed, is still read, and a long name holding a comma is quoted as every long name is
   */
  @Test
  public void routeLeftOutByShortOrLongNameAndNamedByBoth(){
    registerServiceAndRoutedServicesLayers();
    String tamworthLongName = "Tamworth to North Tamworth via Tamworth Hospital (Loop Service)";
    String echucaLongName = "Melbourne - Echuca/Moama Via Bendigo or Heathcote";
    String traralgonLongName = "Melbourne - Traralgon Via Pakenham, Moe & Morwell";
    settings.excludeGtfsRoute("431", "City Martin Place to Glebe Point");
    settings.excludeGtfsRoute(null, echucaLongName);
    settings.excludeGtfsRoute("11CN", null);
    data = new GtfsServicesHandlerData(settings, serviceNetwork, routedServices, new GtfsServicesHandlerProfiler());
    var routesHandler = new GtfsPlanitFileHandlerRoutes(data);

    routesHandler.handle(createGtfsRoute("74-431-sj2-1", "3", "431", "City Martin Place to Glebe Point"));
    routesHandler.handle(createGtfsRoute("53-431-sj2-1", "3", "431", tamworthLongName));
    routesHandler.handle(createGtfsRoute("1-Ech-B-mjp-1", "2", null, echucaLongName));
    routesHandler.handle(createGtfsRoute("1-Ech-C-mjp-1", "2", null, null));
    routesHandler.handle(createGtfsRoute("1-11C-N-sj2-1", "3", "11CN", "Gosford, then Tuggerah, Wyong"));
    routesHandler.handle(createGtfsRoute("1-V48-B-mjp-1", "2", null, traralgonLongName));
    assertNull(data.getRoutedServiceByExternalId("74-431-sj2-1"));
    var tamworth = data.getRoutedServiceByExternalId("53-431-sj2-1");
    assertEquals("431", tamworth.getName());
    assertEquals(tamworthLongName, tamworth.getNameDescription());
    assertEquals("431,\"" + tamworthLongName + "\"", tamworth.getNameAndNameDescription());
    assertNull(data.getRoutedServiceByExternalId("1-Ech-B-mjp-1"));
    var withoutNames = data.getRoutedServiceByExternalId("1-Ech-C-mjp-1");
    assertFalse(withoutNames.hasName());
    assertFalse(withoutNames.hasNameDescription());
    assertEquals("null,null", withoutNames.getNameAndNameDescription());
    assertNull(data.getRoutedServiceByExternalId("1-11C-N-sj2-1"));
    var traralgon = data.getRoutedServiceByExternalId("1-V48-B-mjp-1");
    assertFalse(traralgon.hasName());
    assertEquals(traralgonLongName, traralgon.getNameDescription());
    assertEquals("null,\"" + traralgonLongName + "\"", traralgon.getNameAndNameDescription());
    assertEquals(3, data.getDiagnostics().getOccurrences(GtfsEntityIssue.ROUTE_EXCLUDED_BY_SETTINGS));
  }

  /**
   * An entry giving a short name alone matches every route of that short name, whatever its long name: both bus routes
   * 431 of the Sydney feed are left out by it, each listed in the persisted discards with that same entry
   *
   * @throws IOException when the discards cannot be read back
   */
  @Test
  public void everyRouteOfAShortNameLeftOutByItAlone() throws IOException {
    registerServiceAndRoutedServicesLayers();
    settings.excludeGtfsRoute("431", null);
    data = new GtfsServicesHandlerData(settings, serviceNetwork, routedServices, new GtfsServicesHandlerProfiler());
    var routesHandler = new GtfsPlanitFileHandlerRoutes(data);

    routesHandler.handle(createGtfsRoute("74-431-sj2-1", "3", "431", "City Martin Place to Glebe Point"));
    routesHandler.handle(createGtfsRoute(
        "53-431-sj2-1", "3", "431", "Tamworth to North Tamworth via Tamworth Hospital (Loop Service)"));
    assertNull(data.getRoutedServiceByExternalId("74-431-sj2-1"));
    assertNull(data.getRoutedServiceByExternalId("53-431-sj2-1"));
    assertEquals(2, data.getDiagnostics().getOccurrences(GtfsEntityIssue.ROUTE_EXCLUDED_BY_SETTINGS));

    /* each route's row ends with the entry that left it out, after the route's id */
    data.getDiagnostics().persist(tempDir, true);
    var entriesLeavingOut = Files.readAllLines(tempDir.resolve("gtfs_discards.csv"), StandardCharsets.UTF_8).stream()
        .filter(row -> row.contains(GtfsEntityIssue.ROUTE_EXCLUDED_BY_SETTINGS.name()))
        .map(row -> row.substring(row.indexOf("-sj2-1") + "-sj2-1".length()))
        .collect(Collectors.toList());
    assertEquals(2, entriesLeavingOut.size());
    assertEquals(entriesLeavingOut.get(0), entriesLeavingOut.get(1));
  }

  /**
   * A short name alone, given as the only routes read and as routes logged, reads and logs every route of that short
   * name, and leaves out every other route, recorded in the diagnostics: both bus routes 431 of the Sydney feed are
   * read and logged, route 438X left out
   */
  @Test
  public void everyRouteOfAShortNameReadOnlyAndLoggedByItAlone(){
    registerServiceAndRoutedServicesLayers();
    settings.includeOnlyGtfsRoute("431", null);
    settings.activateLoggingForGtfsRoute("431", null);
    data = new GtfsServicesHandlerData(settings, serviceNetwork, routedServices, new GtfsServicesHandlerProfiler());
    var routesHandler = new GtfsPlanitFileHandlerRoutes(data);

    routesHandler.handle(createGtfsRoute("74-431-sj2-1", "3", "431", "City Martin Place to Glebe Point"));
    routesHandler.handle(createGtfsRoute(
        "53-431-sj2-1", "3", "431", "Tamworth to North Tamworth via Tamworth Hospital (Loop Service)"));
    routesHandler.handle(createGtfsRoute("74-438-X-sj2-1", "3", "438X", "City Martin Place to Abbotsford"));
    assertTrue(data.isGtfsRouteLogged("74-431-sj2-1"));
    assertTrue(data.isGtfsRouteLogged("53-431-sj2-1"));
    assertNull(data.getRoutedServiceByExternalId("74-438-X-sj2-1"));
    assertFalse(data.isGtfsRouteLogged("74-438-X-sj2-1"));
    assertEquals(1, data.getDiagnostics().getOccurrences(GtfsEntityIssue.ROUTE_NOT_INCLUDED_BY_SETTINGS));
  }

  /**
   * Each route type maps to the PLANit modes of the route types of the GTFS reference and of Google's extended route
   * types (design D16), the primary mode first: the original route types for either choice, the extended ones for the
   * extended choice only, and a route type no PLANit mode carries, such as an aerial lift, to none. Cable tram,
   * funicular and monorail go to tram, as PLANitOSM maps those railways, metro and underground to subway
   */
  @Test
  public void routeTypesMappedAsTheReference(){
    Map<RouteType, List<PredefinedModeType>> original = new HashMap<>();
    original.put(RouteType.TRAM_LIGHTRAIL, List.of(PredefinedModeType.LIGHTRAIL, PredefinedModeType.TRAM));
    original.put(RouteType.SUBWAY_METRO, List.of(PredefinedModeType.SUBWAY));
    original.put(RouteType.RAIL, List.of(PredefinedModeType.TRAIN));
    original.put(RouteType.BUS, List.of(PredefinedModeType.BUS));
    original.put(RouteType.TROLLEY_BUS, List.of(PredefinedModeType.BUS));
    original.put(RouteType.FERRY, List.of(PredefinedModeType.FERRY));
    List.of(RouteType.CABLE_TRAM, RouteType.FUNICULAR, RouteType.MONO_RAIL).forEach(
        routeType -> original.put(routeType, List.of(PredefinedModeType.TRAM)));

    Map<RouteType, List<PredefinedModeType>> extended = new HashMap<>(original);
    var trainTypes = RouteType.getInValueRange((short) 100, (short) 117);
    trainTypes.addAll(List.of(RouteType.URBAN_RAILWAY_SERVICE, RouteType.URBAN_RAILWAY_SERVICE_ALT,
        RouteType.ALL_URBAN_RAILWAY_SERVICES, RouteType.RAIL_TAXI_SERVICE));
    trainTypes.forEach(routeType -> extended.put(routeType, List.of(PredefinedModeType.TRAIN)));
    var busTypes = RouteType.getInValueRange((short) 200, (short) 209);
    busTypes.addAll(RouteType.getInValueRange((short) 700, (short) 716));
    busTypes.add(RouteType.TROLLEYBUS_SERVICE);
    busTypes.forEach(routeType -> extended.put(routeType, List.of(PredefinedModeType.BUS)));
    List.of(RouteType.METRO_SERVICE, RouteType.UNDERGROUND_SERVICE).forEach(
        routeType -> extended.put(routeType, List.of(PredefinedModeType.SUBWAY)));
    List.of(RouteType.MONORAIL, RouteType.FUNICULAR_SERVICE).forEach(
        routeType -> extended.put(routeType, List.of(PredefinedModeType.TRAM)));
    RouteType.getInValueRange((short) 900, (short) 906).forEach(routeType -> extended.put(
        routeType, List.of(PredefinedModeType.TRAM, PredefinedModeType.LIGHTRAIL)));
    List.of(RouteType.WATER_TRANSPORT_SERVICE, RouteType.FERRY_SERVICE, RouteType.WATER_TAXI_SERVICE).forEach(
        routeType -> extended.put(routeType, List.of(PredefinedModeType.FERRY)));

    for (var expected : Map.of(RouteTypeChoice.ORIGINAL, original, RouteTypeChoice.EXTENDED, extended).entrySet()) {
      var choiceSettings = new GtfsServicesReaderSettings("InputSource", "country", expected.getKey());
      for (var routeType : RouteType.values()) {
        assertEquals(expected.getValue().get(routeType), choiceSettings.getActivatedPlanitPredefinedModes(routeType),
            expected.getKey() + " " + routeType);
      }
    }
  }

  /**
   * A trip taken up and lying wholly outside the bounding area is counted once as outside it (design D16), not again
   * at each stop time of a later trip not taken up, nor once more at the end of the feed: here trip a, followed by trip
   * b whose two stop times depart before the time period, and by trip c, never taken up, the last of the feed
   */
  @Test
  public void tripOutsideTheAreaCountedOnce(){
    registerServiceAndRoutedServicesLayers();
    settings.setDayOfWeek(DayOfWeek.MONDAY);
    settings.addTimePeriodFilter(LocalTime.of(6, 0), LocalTime.of(9, 59, 59));
    settings.setBoundingArea(new Envelope(151.20, 151.21, -33.87, -33.86));
    data = new GtfsServicesHandlerData(settings, serviceNetwork, routedServices, new GtfsServicesHandlerProfiler());
    new GtfsPlanitFileHandlerRoutes(data).handle(createGtfsRoute("r1", "3", "1", null));
    data.registerServiceIdCalendarAsActive(createGtfsCalendarRunningEveryDay("s1"));
    var tripsHandler = new GtfsPlanitFileHandlerTrips(data);
    List.of("a", "b", "c").forEach(tripId -> tripsHandler.handle(createGtfsTrip(tripId, "r1", "s1")));
    /* the stops of the trips are outside the area, the one stop within it there for the area to be known */
    data.registerGtfsStopWithinArea("in");

    var stopTimesHandler = new GtfsPlanitFileHandlerStopTimes(data);
    stopTimesHandler.handle(createGtfsStopTime("a", "out1", "07:00:00", 1));
    stopTimesHandler.handle(createGtfsStopTime("a", "out2", "07:10:00", 2));
    stopTimesHandler.handle(createGtfsStopTime("b", "out3", "05:00:00", 1));
    stopTimesHandler.handle(createGtfsStopTime("b", "out4", "05:10:00", 2));
    stopTimesHandler.handle(createGtfsStopTime("c", "out5", "05:30:00", 1));
    stopTimesHandler.settleFinalTrip();
    assertEquals(1, data.getDiagnostics().getOccurrences(GtfsEntityIssue.TRIP_OUTSIDE_BOUNDING_AREA));
  }
}
