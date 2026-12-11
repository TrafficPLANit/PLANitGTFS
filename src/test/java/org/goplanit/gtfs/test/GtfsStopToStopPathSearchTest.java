package org.goplanit.gtfs.test;

import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityIssue;
import org.goplanit.gtfs.converter.intermodal.GtfsIntermodalReaderSettings;
import org.goplanit.gtfs.converter.intermodal.GtfsServicesAndZoningReaderIntegrator;
import org.goplanit.gtfs.converter.service.handler.GtfsServicesHandlerData;
import org.goplanit.logging.Logging;
import org.goplanit.network.MacroscopicNetwork;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.network.layer.macroscopic.AccessGroupPropertiesFactory;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.geo.PlanitJtsCrsUtils;
import org.goplanit.utils.geo.PlanitJtsUtils;
import org.goplanit.utils.graph.directed.EdgeSegment;
import org.goplanit.utils.id.IdGenerator;
import org.goplanit.utils.id.IdGroupingToken;
import org.goplanit.utils.locale.CountryNames;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.mode.PredefinedModeType;
import org.goplanit.utils.network.layer.MacroscopicNetworkLayer;
import org.goplanit.utils.network.layer.macroscopic.MacroscopicLinkSegment;
import org.goplanit.utils.network.layer.macroscopic.MacroscopicLinkSegmentType;
import org.goplanit.utils.network.layer.physical.Node;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.time.ExtendedLocalTime;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.TransferZoneType;
import org.goplanit.utils.zoning.connectoid.ZoneConnectoidType;
import org.goplanit.zoning.Zoning;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Point;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the GTFS reader's stop to stop path search where a bus leg would turn back at the stop it leaves, on a small
 * hand-made network in meters: two stops facing each other at the two ends of a two-way link, with a block beyond the
 * first stop to drive round, and a train, which may turn back at a stop, on the same network. The zoning, service
 * network and routed services are built by hand, and the integration of services and stops is run with a given
 * distance between the two stops, as the feed's {@code shape_dist_traveled} gives it
 *
 * @author markr
 */
public class GtfsStopToStopPathSearchTest {

  /** the logger, giving the log output PLANit's format */
  private static Logger LOGGER = null;

  /** GTFS stop the leg leaves */
  private static final String STOP_A = "A";

  /** GTFS stop the leg arrives at */
  private static final String STOP_B = "B";

  /** the network the stops are on */
  private MacroscopicNetwork network;

  /** its only layer */
  private MacroscopicNetworkLayer layer;

  /** the bus mode */
  private Mode bus;

  /** the train mode */
  private Mode train;

  /** a way buses and trains may both use, so a case can run either on the same drawn network */
  private MacroscopicLinkSegmentType way;

  /** nodes by index, in the order they were created */
  private final List<Node> nodes = new ArrayList<>();

  /** the zoning holding the stops */
  private Zoning zoning;

  /** transfer zone of each GTFS stop */
  private final Map<String, TransferZone> transferZoneByGtfsStopId = new HashMap<>();

  /** the location of the GTFS stops given one, in the network's meters, the transfer zones near them candidates */
  private final Map<String, Point> locationByGtfsStopId = new HashMap<>();

  /** the transfer zones taken as created by the GTFS reader */
  private final Set<TransferZone> createdTransferZones = new HashSet<>();

  /** the service network on the layer */
  private ServiceNetwork serviceNetwork;

  /** the routed services on the service network */
  private RoutedServices routedServices;

  /** the leg segment from stop A to stop B, the one whose path is searched */
  private ServiceLegSegment legSegment;

  /** the integrator of the last integration, for its diagnostics */
  private GtfsServicesAndZoningReaderIntegrator integrator;

  /**
   * Register a node at a position
   *
   * @param x meters east
   * @param y meters north
   * @return index of the node
   */
  private int node(double x, double y) {
    var node = layer.getNodes().getFactory().registerNew();
    node.setPosition(PlanitJtsUtils.createPoint(x, y));
    nodes.add(node);
    return nodes.size() - 1;
  }

  /**
   * A link from node a to node b, straight, as long as the distance between them, with a segment from a to b and, when
   * two-way, from b to a
   *
   * @param a index of node A
   * @param b index of node B
   * @param twoWay when true a segment in each direction
   */
  private void link(int a, int b, boolean twoWay) {
    var nodeA = nodes.get(a);
    var nodeB = nodes.get(b);
    var geometry = PlanitJtsUtils.createLineString(
        new Coordinate[]{nodeA.getPosition().getCoordinate(), nodeB.getPosition().getCoordinate()});
    var link = layer.getLinks().getFactory().registerNew(nodeA, nodeB, geometry.getLength() / 1000, true);
    link.setGeometry(geometry);
    layer.getLinkSegments().getFactory().registerNew(link, way, true, true);
    if (twoWay) {
      layer.getLinkSegments().getFactory().registerNew(link, way, false, true);
    }
  }

  /**
   * The link segment from node a to node b
   *
   * @param a index of its upstream node
   * @param b index of its downstream node
   * @return the link segment
   */
  private MacroscopicLinkSegment segment(int a, int b) {
    return (MacroscopicLinkSegment) nodes.get(a).getLinkSegment(nodes.get(b));
  }

  /**
   * A transfer zone for buses and trains at the downstream node of its first access link segment, with a connectoid at
   * the downstream node of each access link segment, vehicles stopping there coming along it
   *
   * @param externalId of the zone
   * @param accessLinkSegments the vehicles stop at the end of
   * @return the transfer zone
   */
  private TransferZone transferZone(String externalId, MacroscopicLinkSegment... accessLinkSegments) {
    var transferZone = zoning.getTransferZones().getFactory().registerNew(TransferZoneType.POLE, true);
    transferZone.setExternalId(externalId);
    transferZone.setGeometry(accessLinkSegments[0].getDownstreamVertex().getPosition());
    for (var accessLinkSegment : accessLinkSegments) {
      var connectoid = zoning.getTransferConnectoids().getFactory().registerNewWithDirectedEntry(
          transferZone, true, accessLinkSegment, ZoneConnectoidType.PT_VEHICLE_STOP);
      var accessZoneEntry = connectoid.getAccessZoneEntry(transferZone, ZoneConnectoidType.PT_VEHICLE_STOP);
      accessZoneEntry.addExplicitAllowedMode(bus);
      accessZoneEntry.addExplicitAllowedMode(train);
    }
    return transferZone;
  }

  /**
   * A stop of buses and trains for a GTFS stop: its transfer zone, see
   * {@link #transferZone(String, MacroscopicLinkSegment...)}, mapped to the GTFS stop
   *
   * @param gtfsStopId of the stop
   * @param accessLinkSegments the vehicles stop at the end of
   * @return the stop's transfer zone
   */
  private TransferZone stop(String gtfsStopId, MacroscopicLinkSegment... accessLinkSegments) {
    var transferZone = transferZone(gtfsStopId, accessLinkSegments);
    transferZoneByGtfsStopId.put(gtfsStopId, transferZone);
    return transferZone;
  }

  /**
   * Stop A at node 0 on a one-way track running east, 2-&gt;0-&gt;1, and a one-way track running west 10 m north of
   * it, 4-&gt;3, which the track east does not reach. Stop B's transfer zone has its connectoid on the track west, at
   * node 3; a platform's transfer zone, mapped to no GTFS stop, has its connectoid on the track east, at node 1, 5 m
   * from stop B's location, within the search radius
   * <pre>
   *              3 &lt;--100-- 4      track west; stop B's zone at 3, reached along 4-&gt;3
   *              .  stop B at (100, 5)
   *   2 --50--&gt; 0 --100--&gt; 1      track east; stop A at 0 along 2-&gt;0, the platform's zone at 1 along 0-&gt;1
   * </pre>
   *
   * @return the platform's transfer zone
   */
  private TransferZone createStopBesideAPlatformOnTheOtherTrack() {
    node(0, 0);
    node(100, 0);
    node(-50, 0);
    node(100, 10);
    node(200, 10);
    link(2, 0, false);
    link(0, 1, false);
    link(4, 3, false);
    stop(STOP_A, segment(2, 0));
    stop(STOP_B, segment(4, 3));
    locationByGtfsStopId.put(STOP_B, PlanitJtsUtils.createPoint(100, 5));
    return transferZone("platform", segment(0, 1));
  }

  /**
   * A service with one trip from stop A to stop B, over a leg segment of the service network
   *
   * @param mode of the service
   */
  private void createServiceFromAtoB(Mode mode) {
    var serviceLayer = serviceNetwork.getTransportLayers().getFactory().registerNew(layer);
    var serviceNodeA = serviceLayer.getServiceNodes().getFactory().registerNew();
    serviceNodeA.setExternalId(STOP_A);
    var serviceNodeB = serviceLayer.getServiceNodes().getFactory().registerNew();
    serviceNodeB.setExternalId(STOP_B);
    var leg = serviceLayer.getLegs().getFactory().registerNew(serviceNodeA, serviceNodeB, true);
    legSegment = serviceLayer.getLegSegments().getFactory().registerNew(leg, true, true);

    var routedServicesLayer = routedServices.getLayers().getFactory().registerNew(serviceLayer);
    var service = routedServicesLayer.getServicesByMode(mode).getFactory().registerNew();
    var trip = service.getTripInfo().getScheduleBasedTrips().getFactory().registerNew();
    trip.getDepartures().getFactory().registerNew(ExtendedLocalTime.of("08:00:00"));
    trip.addRelativeLegSegmentTiming(legSegment, LocalTime.of(0, 1), LocalTime.of(0, 0));
  }

  /**
   * Stop A at node 0, buses coming from node 4, and stop B at node 4, buses coming from node 0: facing each other at
   * the two ends of a two-way link of 25 m, a bus going from A to B turning back at A. Beyond node 0 a block 0-1-2-3,
   * one-way round, 100 m a side
   * <pre>
   *   3 &lt;--100-- 2
   *   |          ^
   *  100        100       block one-way 0-&gt;1-&gt;2-&gt;3-&gt;0
   *   v          |
   *   0 --100--&gt; 1        stop A at 0, reached along 4-&gt;0
   *   |
   *   25                  two-way
   *   |
   *   4                   stop B at 4, reached along 0-&gt;4
   * </pre>
   */
  private void createFacingStopsWithBlockBeyond() {
    node(0, 100);
    node(100, 100);
    node(100, 200);
    node(0, 200);
    link(0, 1, false);
    link(1, 2, false);
    link(2, 3, false);
    link(3, 0, false);
    node(0, 75);
    link(0, 4, true);
  }

  /**
   * Integrate the services and stops, the GTFS feed giving the given distance between stop A and stop B
   *
   * @param shapeDistTraveledMeters between the stops, null when the feed gives none
   * @return the link segments of the leg from stop A to stop B
   */
  private List<EdgeSegment> integrate(Double shapeDistTraveledMeters) {
    Function<ServiceLegSegment, Double> shapeDistTraveledMetersByLegSegment =
        segment -> segment == legSegment ? shapeDistTraveledMeters : null;
    integrator = new GtfsServicesAndZoningReaderIntegrator(
        new GtfsIntermodalReaderSettings(CountryNames.AUSTRALIA),
        zoning,
        serviceNetwork,
        routedServices,
        GtfsServicesHandlerData.getServiceNodeToGtfsStopIdMapping(),
        transferZoneByGtfsStopId::get,
        /* stops without a location have no transfer zone near them as candidates */
        locationByGtfsStopId::get,
        gtfsStopId -> null,
        createdTransferZones::contains,
        /* attach as the zoning reader does, for what this test checks: the stop's id on the zone and its mapping */
        (gtfsStopId, transferZone) -> {
          transferZone.appendExternalId(gtfsStopId);
          transferZoneByGtfsStopId.put(gtfsStopId, transferZone);
        },
        shapeDistTraveledMetersByLegSegment);
    integrator.execute();
    return new ArrayList<>(legSegment.getPhysicalParentSegments());
  }

  /**
   * Create the logger once for all tests of the class
   *
   * @throws Exception when the log file cannot be opened
   */
  @BeforeAll
  public static void setUpLogger() throws Exception {
    if (LOGGER == null) {
      LOGGER = Logging.createLogger(GtfsStopToStopPathSearchTest.class);
    }
  }

  /** Close the logger after all tests of the class */
  @AfterAll
  public static void tearDownLogger() {
    Logging.closeLogger(LOGGER);
  }

  /**
   * A network in meters with a layer for buses and trains, an empty zoning, service network and routed services on it
   */
  @BeforeEach
  public void setUp() {
    IdGenerator.reset();
    var token = IdGroupingToken.collectGlobalToken();
    network = new MacroscopicNetwork(token);
    network.setCoordinateReferenceSystem(PlanitJtsCrsUtils.CARTESIANCRS);
    bus = network.getModes().getFactory().registerNew(PredefinedModeType.BUS);
    train = network.getModes().getFactory().registerNew(PredefinedModeType.TRAIN);
    layer = network.getTransportLayers().getFactory().registerNew();
    layer.registerSupportedModes(List.of(bus, train));
    way = layer.getLinkSegmentTypes().getFactory().registerNew("way", 1800, 180);
    AccessGroupPropertiesFactory.createOnLinkSegmentType(way, 50, List.of(bus, train));

    zoning = new Zoning(token, layer.getLayerIdGroupingToken());
    zoning.setCoordinateReferenceSystem(PlanitJtsCrsUtils.CARTESIANCRS);
    serviceNetwork = new ServiceNetwork(token, network);
    routedServices = new RoutedServices(token, serviceNetwork);
  }

  /** Reset the ids after each test */
  @AfterEach
  public void tearDown() {
    IdGenerator.reset();
    nodes.clear();
    transferZoneByGtfsStopId.clear();
    locationByGtfsStopId.clear();
    createdTransferZones.clear();
  }

  /**
   * "The bus drives round": the feed gives 420 m between the stops, close to the 425 m round the block and far from
   * the 25 m of the U-turn, so the leg leaves node 0 by the block, comes back and ends on stop B's link
   */
  @Test
  public void busDrivesRound() {
    createFacingStopsWithBlockBeyond();
    stop(STOP_A, segment(4, 0));
    stop(STOP_B, segment(0, 4));
    createServiceFromAtoB(bus);

    var path = integrate(420.0);

    assertEquals(List.of(segment(0, 1), segment(1, 2), segment(2, 3), segment(3, 0), segment(0, 4)), path);
  }

  /**
   * "The bus drives round", in the middle of a road: stop A's node has no other exit than the road on, so the bus
   * drives on to a loop beyond the next node and comes back along the same road, 549 m, close to the 520 m of the feed
   * <pre>
   *                       3
   *                     ^   \
   *                   100    100     loop one-way 1-&gt;2-&gt;3-&gt;1
   *                   /       v
   *   4 --25-- 0 --100-- 1 --100--&gt; 2      4-0 and 0-1 two-way
   *   stop B at 4 reached along 0-&gt;4, stop A at 0 reached along 4-&gt;0
   * </pre>
   */
  @Test
  public void busDrivesRoundBackAlongTheSameRoad() {
    node(0, 0);
    node(100, 0);
    node(200, 0);
    node(150, 100);
    node(-25, 0);
    link(0, 1, true);
    link(1, 2, false);
    link(2, 3, false);
    link(3, 1, false);
    link(0, 4, true);
    stop(STOP_A, segment(4, 0));
    stop(STOP_B, segment(0, 4));
    createServiceFromAtoB(bus);

    var path = integrate(520.0);

    assertEquals(List.of(segment(0, 1), segment(1, 2), segment(2, 3), segment(3, 1), segment(1, 0), segment(0, 4)),
        path);
  }

  /** "The bus turns at the stop": the feed gives 30 m, so the leg is stop B's link alone, turning back at stop A */
  @Test
  public void busTurnsAtTheStop() {
    createFacingStopsWithBlockBeyond();
    stop(STOP_A, segment(4, 0));
    stop(STOP_B, segment(0, 4));
    createServiceFromAtoB(bus);

    var path = integrate(30.0);

    assertEquals(List.of(segment(0, 4)), path);
  }

  /** "No distance in the feed": without a distance the leg drives round the block */
  @Test
  public void noDistanceDrivesRound() {
    createFacingStopsWithBlockBeyond();
    stop(STOP_A, segment(4, 0));
    stop(STOP_B, segment(0, 4));
    createServiceFromAtoB(bus);

    var path = integrate(null);

    assertEquals(List.of(segment(0, 1), segment(1, 2), segment(2, 3), segment(3, 0), segment(0, 4)), path);
  }

  /**
   * "A dead end": node 0 has no other exit, so the leg turns back at stop A whatever distance the feed gives
   * <pre>
   *   0        stop A, reached along 1-&gt;0, a dead end
   *   |
   *   25       two-way
   *   |
   *   1        stop B, reached along 0-&gt;1
   * </pre>
   */
  @Test
  public void deadEndTurnsBack() {
    node(0, 100);
    node(0, 75);
    link(0, 1, true);
    stop(STOP_A, segment(1, 0));
    stop(STOP_B, segment(0, 1));
    createServiceFromAtoB(bus);

    var path = integrate(420.0);

    assertEquals(List.of(segment(0, 1)), path);
  }

  /**
   * "A stop also reached from another direction": stop A is also reached along the block's 3-&gt;0, from which stop B's
   * link leads on without turning back, so the leg is stop B's link alone, even with the feed's distance favouring the
   * way round from 4-&gt;0
   */
  @Test
  public void stopAlsoReachedFromAnotherDirectionLeadsOn() {
    createFacingStopsWithBlockBeyond();
    stop(STOP_A, segment(4, 0), segment(3, 0));
    stop(STOP_B, segment(0, 4));
    createServiceFromAtoB(bus);

    var path = integrate(420.0);

    assertEquals(List.of(segment(0, 4)), path);
  }

  /**
   * "Rail": a train may turn back at a stop, so its leg is stop B's link alone, turning back at stop A, even with the
   * feed's distance favouring the way round the block, where a bus drives round
   */
  @Test
  public void trainTurnsBackAtTheStop() {
    createFacingStopsWithBlockBeyond();
    stop(STOP_A, segment(4, 0));
    stop(STOP_B, segment(0, 4));
    createServiceFromAtoB(train);

    var path = integrate(420.0);

    assertEquals(List.of(segment(0, 4)), path);
  }

  /**
   * "A stop on a transfer zone the GTFS reader created": the train reaches stop B only on the platform's track, so the
   * routes choose the platform's connectoid, and stop B moves to the platform's zone instead of its own zone gaining an
   * access entry there
   */
  @Test
  public void stopOnCreatedTransferZoneMovesToTheZoneWhoseConnectoidItTakes() {
    var platform = createStopBesideAPlatformOnTheOtherTrack();
    var createdForStopB = transferZoneByGtfsStopId.get(STOP_B);
    createdTransferZones.add(createdForStopB);
    createServiceFromAtoB(train);

    var path = integrate(null);

    assertEquals(List.of(segment(0, 1)), path);
    assertSame(platform, transferZoneByGtfsStopId.get(STOP_B));
    assertTrue(platform.containsExternalId(STOP_B));
    var platformConnectoid = zoning.getTransferConnectoids().stream()
        .filter(connectoid -> connectoid.hasAccessZoneEntry(platform, ZoneConnectoidType.PT_VEHICLE_STOP))
        .findFirst().orElseThrow();
    assertFalse(platformConnectoid.hasAccessZoneEntry(createdForStopB, ZoneConnectoidType.PT_VEHICLE_STOP));
  }

  /**
   * "A stop on a transfer zone the GTFS reader did not create": as above, but stop B's zone stays, gaining an access
   * entry on the platform's connectoid, as the zone probably should have had that connectoid already
   */
  @Test
  public void stopOnOtherTransferZoneTakesAnAccessEntry() {
    var platform = createStopBesideAPlatformOnTheOtherTrack();
    var stopBZone = transferZoneByGtfsStopId.get(STOP_B);
    createServiceFromAtoB(train);

    var path = integrate(null);

    assertEquals(List.of(segment(0, 1)), path);
    assertSame(stopBZone, transferZoneByGtfsStopId.get(STOP_B));
    assertFalse(platform.containsExternalId(STOP_B));
    var platformConnectoid = zoning.getTransferConnectoids().stream()
        .filter(connectoid -> connectoid.hasAccessZoneEntry(platform, ZoneConnectoidType.PT_VEHICLE_STOP))
        .findFirst().orElseThrow();
    assertTrue(platformConnectoid.hasAccessZoneEntry(stopBZone, ZoneConnectoidType.PT_VEHICLE_STOP));
  }

  /**
   * "Two transfer zones the GTFS reader created": as above, but the platform's zone was created by the reader too, so
   * the two stops are closely linked somehow; stop B stays, and each zone gains the other's connectoid, the pair
   * recorded as an issue to inspect
   */
  @Test
  public void stopOnCreatedTransferZoneSharesConnectoidsWithCreatedZoneNearby() {
    var platform = createStopBesideAPlatformOnTheOtherTrack();
    var createdForStopB = transferZoneByGtfsStopId.get(STOP_B);
    createdTransferZones.add(createdForStopB);
    createdTransferZones.add(platform);
    createServiceFromAtoB(train);

    var path = integrate(null);

    assertEquals(List.of(segment(0, 1)), path);
    assertSame(createdForStopB, transferZoneByGtfsStopId.get(STOP_B));
    assertFalse(platform.containsExternalId(STOP_B));
    var platformConnectoid = zoning.getTransferConnectoids().stream()
        .filter(connectoid -> connectoid.hasAccessZoneEntry(platform, ZoneConnectoidType.PT_VEHICLE_STOP))
        .findFirst().orElseThrow();
    var stopBConnectoid = zoning.getTransferConnectoids().stream()
        .filter(connectoid -> connectoid.getReferenceVertex().equals(nodes.get(3)))
        .findFirst().orElseThrow();
    assertTrue(platformConnectoid.hasAccessZoneEntry(createdForStopB, ZoneConnectoidType.PT_VEHICLE_STOP));
    assertTrue(stopBConnectoid.hasAccessZoneEntry(platform, ZoneConnectoidType.PT_VEHICLE_STOP));
    assertEquals(1, integrator.getPlanitEntityDiagnostics().getOccurrences(
        GtfsPlanitEntityIssue.TRANSFER_ZONE_SHARES_CONNECTOIDS_WITH_CREATED_ZONE));
  }
}
