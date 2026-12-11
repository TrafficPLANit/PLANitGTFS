package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityIssue;
import org.goplanit.gtfs.converter.intermodal.GtfsStopAccessNodeChoice.LegSegmentOptions;
import org.goplanit.gtfs.parallel.AStarPtLegSegmentBatchExecutorService;
import org.goplanit.gtfs.parallel.LegSegmentPathOptions;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;

import org.goplanit.utils.path.SimpleDirectedPath;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.logging.Logger;

import static org.goplanit.utils.zoning.connectoid.ZoneConnectoidType.PT_VEHICLE_STOP;

/**
 * Applies the leg segments whose GTFS stops take their access node from the routes through them, after
 * {@link AStarPtLegSegmentBatchExecutorService} has searched their paths and kept them back: it chooses each such GTFS
 * stop's access node with {@link GtfsStopAccessNodeChoice}, then chooses and sets each leg segment's path between its
 * stops' chosen access nodes, in the order the A* executor submitted them, on one thread.
 * <pre>
 *   var aStarExecutor = AStarPtLegSegmentBatchExecutorService.create(batchData, Mode::isRailMode);
 *   aStarExecutor.execute();
 *   AcyclicPtLegSegmentExecutor.create(aStarExecutor, isCreatedTransferZone, attachGtfsStopToTransferZone).execute();
 * </pre>
 * <p>
 * Why: a platform with tracks on both faces, or a terminus left both ways, gives a GTFS stop several access nodes, and
 * a leg segment alone cannot tell which its trains use. The choice weighs every route through the stop with PLANit's
 * acyclic min/max search over the paths. For example, at a terminus where trains arrive on one track and leave on
 * another, the routes through it decide the node, not whichever leg segment came first. A run gives the same result every time: the choice
 * is fixed by its inputs, and the paths are set in submission order.
 * </p>
 */
public final class AcyclicPtLegSegmentExecutor {

  /** the logger */
  private static final Logger LOGGER = Logger.getLogger(AcyclicPtLegSegmentExecutor.class.getCanonicalName());

  /**
   * Give a transfer zone a vehicle stop access entry on a connectoid for a mode, copying the connectoid's entry for
   * another zone
   *
   * @param connectoid to give the entry on
   * @param zoneOfEntry the zone whose entry is copied
   * @param transferZone to give the entry to
   * @param mode the entry allows
   */
  /**
   * A leg segment's options for {@link GtfsStopAccessNodeChoice}: its two GTFS stops' service nodes and, for each pair
   * of access nodes a path joins, the length of the shortest such path in metres
   *
   * @param pathOptions the A* search found for the leg segment
   * @return the options
   */
  private static LegSegmentOptions createLegSegmentOptions(
      LegSegmentPathOptions pathOptions) {
    var metresByAccessNodes = new HashMap<Pair<DirectedVertex, DirectedVertex>, Double>();
    pathOptions.pathsByAccessNodes.forEach((upstream, pathsByDownstream) ->
        pathsByDownstream.forEach((downstream, paths) -> paths.stream()
            .mapToDouble(SimpleDirectedPath::computeLengthKm)
            .min()
            .ifPresent(km -> metresByAccessNodes.put(Pair.of(upstream, downstream), km * 1000))));
    return new LegSegmentOptions(pathOptions.legSegment.getUpstreamServiceNode(),
        pathOptions.legSegment.getDownstreamServiceNode(), metresByAccessNodes);
  }

  private static void addAccessEntryCopyingThatOf(
      TransferConnectoid connectoid, TransferZone zoneOfEntry, TransferZone transferZone, Mode mode) {
    var entry = connectoid.getAsDirectedAccessZoneEntry(zoneOfEntry, PT_VEHICLE_STOP);
    connectoid.addAccessLinkSegmentsForZoneAndTypeOf(transferZone, entry, entry.getAccessLinkSegments(), List.of(mode));
  }

  /**
   * Give a GTFS stop's transfer zone an access entry on a connectoid of a transfer zone near the stop, copying the
   * entry of that zone for the leg segment's mode, so the stop's zone holds the connectoid its leg segments use. Once
   * given, the stop's other leg segments find it there
   *
   * @param gtfsStopId of the stop, for the log
   * @param transferZone of the stop
   * @param connectoid of the zone near the stop, at the access node the leg segment uses
   * @param zoneNearby the zone whose access entry the connectoid gives
   * @param mode of the leg segment
   */
  private static void addAccessEntryOnConnectoidOfZoneNearby(
      String gtfsStopId,
      TransferZone transferZone,
      TransferConnectoid connectoid,
      TransferZone zoneNearby,
      Mode mode) {
    addAccessEntryCopyingThatOf(connectoid, zoneNearby, transferZone, mode);
    LOGGER.info(String.format("GTFS stop %s (transfer zone %s) takes the vehicle stop connectoid %s of transfer zone " +
        "%s near it, where the routes through it run best", gtfsStopId, transferZone.getIdsAsString(),
        connectoid.getIdsAsString(), zoneNearby.getIdsAsString()));
  }

  /** the data to work on, from the A* executor */
  private final AcyclicPtLegSegmentExecutionData data;

  /** test of whether the zoning reader created a transfer zone, for a GTFS stop no existing zone matched */
  private final Predicate<TransferZone> isCreatedTransferZone;

  /** attaches a GTFS stop, by its id, to another transfer zone, as the zoning reader attaches a stop to a zone it
   * matches, the mapping from GTFS stop to transfer zone following */
  private final BiConsumer<String, TransferZone> attachGtfsStopToTransferZone;

  /**
   * Constructor
   *
   * @param data to work on
   * @param isCreatedTransferZone true for a transfer zone the zoning reader created
   * @param attachGtfsStopToTransferZone attaches a GTFS stop, by its id, to another transfer zone
   */
  private AcyclicPtLegSegmentExecutor(
      AcyclicPtLegSegmentExecutionData data,
      Predicate<TransferZone> isCreatedTransferZone,
      BiConsumer<String, TransferZone> attachGtfsStopToTransferZone) {
    this.data = data;
    this.isCreatedTransferZone = isCreatedTransferZone;
    this.attachGtfsStopToTransferZone = attachGtfsStopToTransferZone;
  }

  /**
   * The routes' leg segment sequences as {@link GtfsStopAccessNodeChoice} takes them: each leg segment with its
   * options, the same leg segment the same instance in every sequence, a sequence cut where a leg segment is not one of
   * the path options, as its stops' access node is not chosen by the routes
   * <p>
   * Why: the choice links a route's leg segments through the stops they share, so it needs each leg segment's options
   * once, shared by every route passing it. A leg segment without options, one for which the searches found no path,
   * would break that link, so the route is cut there into the parts on either side: for example, a route whose fourth
   * leg segment has no path is weighed as its first three leg segments and the rest.
   * </p>
   *
   * @return the leg segment sequences
   */
  private List<List<LegSegmentOptions>> createLegSegmentSequences() {
    var optionsOf = new HashMap<ServiceLegSegment, LegSegmentOptions>();
    data.getPathOptions().forEach(pathOptions -> optionsOf.put(pathOptions.legSegment,
        createLegSegmentOptions(pathOptions)));
    var legSegmentSequences = new ArrayList<List<LegSegmentOptions>>();
    for (var legSegments : data.getLegSegmentSequences()) {
      var legSegmentSequence = new ArrayList<LegSegmentOptions>();
      for (var legSegment : legSegments) {
        var options = optionsOf.get(legSegment);
        if (options == null) {
          if (!legSegmentSequence.isEmpty()) {
            legSegmentSequences.add(legSegmentSequence);
          }
          legSegmentSequence = new ArrayList<>();
          continue;
        }
        legSegmentSequence.add(options);
      }
      if (!legSegmentSequence.isEmpty()) {
        legSegmentSequences.add(legSegmentSequence);
      }
    }
    return legSegmentSequences;
  }

  /**
   * Give a transfer zone an access entry on each vehicle stop connectoid of another zone allowing the mode, copying
   * the other zone's entry, where it has none yet
   *
   * @param otherZone whose connectoids are shared
   * @param transferZone to give the entries to
   * @param mode the entries allow
   */
  private void addAccessEntriesOnConnectoidsOf(TransferZone otherZone, TransferZone transferZone, Mode mode) {
    var connectoids = data.getConnectoidsOfAccessZone().apply(otherZone);
    if (connectoids == null) {
      return;
    }
    for (var connectoid : connectoids) {
      if (connectoid.hasAccessZoneEntry(otherZone, PT_VEHICLE_STOP) &&
          !connectoid.hasAccessZoneEntry(transferZone, PT_VEHICLE_STOP) &&
          connectoid.getAsDirectedAccessZoneEntry(otherZone, PT_VEHICLE_STOP).isModeAllowed(mode)) {
        addAccessEntryCopyingThatOf(connectoid, otherZone, transferZone, mode);
      }
    }
  }

  /**
   * Let two transfer zones the zoning reader created share their vehicle stop connectoids for the mode, a stop on the
   * one taking the other's connectoid: each zone gains an access entry on the other's connectoids, both keep their
   * stops, and the pair is recorded as an issue
   * <p>
   * Why: zones the reader created for stops near each other, one's routes taking the other's connectoid, mean the
   * two stops are closely linked, misplaced or connected to the network wrongly or in part. Moving a stop would only
   * shuffle the zones, two stops on facing tracks swapping theirs, so both keep their stops and reach each other's
   * connectoids, and the issue lists the pairs to inspect.
   * </p>
   *
   * @param gtfsStopId of the stop whose routes take the other zone's connectoid
   * @param transferZone of the stop
   * @param zoneNearby the other zone
   * @param mode of the leg segment
   */
  private void shareConnectoidsWithCreatedZone(
      String gtfsStopId, TransferZone transferZone, TransferZone zoneNearby, Mode mode) {
    addAccessEntriesOnConnectoidsOf(zoneNearby, transferZone, mode);
    addAccessEntriesOnConnectoidsOf(transferZone, zoneNearby, mode);
    data.getProfiler().getPlanitEntityDiagnostics().registerIssue(
        GtfsPlanitEntityIssue.TRANSFER_ZONE_SHARES_CONNECTOIDS_WITH_CREATED_ZONE, gtfsStopId,
        transferZone.getIdsAsString(), zoneNearby.getIdsAsString(), mode.getName());
    LOGGER.info(String.format("Transfer zones %s and %s, both created for GTFS stops, share their vehicle stop " +
        "connectoids, the routes through GTFS stop %s running best from the other's", transferZone.getIdsAsString(),
        zoneNearby.getIdsAsString(), gtfsStopId));
  }

  /**
   * Let a GTFS stop take the connectoid its leg segment uses when the connectoids at that access node all give access
   * to other transfer zones near the stop. The stop's zone is the one it is mapped to now. When the zoning reader
   * created that zone, the stop moves to the zone the first connectoid gives access to, or, when the reader created
   * that zone too, the two share their connectoids, see
   * {@link #shareConnectoidsWithCreatedZone(String, TransferZone, TransferZone, Mode)}; otherwise its zone gains an
   * access entry on that connectoid
   * <p>
   * Why: a zone the reader created for the stop, because no existing zone matched, and the zone whose connectoid the
   * routes take would otherwise both serve one platform. Moving the stop leaves the created zone without a used
   * connectoid, so the reader's clean-up removes it. A zone that existed before probably should have had the
   * connectoid already, so it gains the entry. For example, a stop on a zone created beside an island platform, whose
   * trains run on the platform's far track, moves to the platform's zone.
   * </p>
   *
   * @param gtfsStopId of the stop
   * @param connectoids of the access node the leg segment uses, null when unknown
   * @param entryZoneOf the zone whose access entry each connectoid gives
   * @param mode of the leg segment
   */
  private void takeConnectoidOfZoneNearby(
      String gtfsStopId,
      List<TransferConnectoid> connectoids,
      Map<TransferConnectoid, TransferZone> entryZoneOf,
      Mode mode) {
    var transferZone = data.getTransferZoneOfGtfsStop().apply(gtfsStopId);
    if (connectoids == null || connectoids.isEmpty() ||
        connectoids.stream().anyMatch(connectoid -> connectoid.hasAccessZoneEntry(transferZone, PT_VEHICLE_STOP))) {
      return;
    }
    var connectoid = connectoids.get(0);
    var zoneNearby = entryZoneOf.get(connectoid);
    if (!isCreatedTransferZone.test(transferZone)) {
      addAccessEntryOnConnectoidOfZoneNearby(gtfsStopId, transferZone, connectoid, zoneNearby, mode);
      return;
    }
    if (isCreatedTransferZone.test(zoneNearby)) {
      shareConnectoidsWithCreatedZone(gtfsStopId, transferZone, zoneNearby, mode);
      return;
    }
    LOGGER.info(String.format("GTFS stop %s moves from transfer zone %s, created for it, to transfer zone %s near " +
        "it, whose vehicle stop connectoid %s the routes through it run best from", gtfsStopId,
        transferZone.getIdsAsString(), zoneNearby.getIdsAsString(), connectoid.getIdsAsString()));
    attachGtfsStopToTransferZone.accept(gtfsStopId, zoneNearby);
  }

  /**
   * Apply the path options with each GTFS stop's access node chosen: keep only the chosen access node of each of a leg
   * segment's stops, choose and set its path in submission order, and let
   * each of its stops take a nearby zone's connectoid where its path uses one, see
   * {@link #takeConnectoidOfZoneNearby(String, List, Map, Mode)}
   *
   * @param accessNodes each GTFS stop's service node with its chosen access node
   */
  private void applyPathOptions(Map<DirectedVertex, DirectedVertex> accessNodes) {
    long validPathsFound = 0;
    for (var pathOptions : data.getPathOptions()) {
      pathOptions.reduceToAccessNodes(
          accessNodes.get(pathOptions.legSegment.getUpstreamServiceNode()),
          accessNodes.get(pathOptions.legSegment.getDownstreamServiceNode()));
      pathOptions.apply(data.getProfiler(), data.getConnectoidsOfAccessZone(), data.getDiscardIssueOf());
      if (pathOptions.legSegment.hasPhysicalParentSegments()) {
        validPathsFound++;
        var path = pathOptions.legSegment.getPhysicalParentSegments();
        takeConnectoidOfZoneNearby(pathOptions.gtfsStopIdUpstream,
            pathOptions.upstreamConnectoidsByAccessNode.get(path.get(0).getUpstreamVertex()),
            pathOptions.upstreamEntryZoneOf, pathOptions.mode);
        takeConnectoidOfZoneNearby(pathOptions.gtfsStopIdDownstream,
            pathOptions.downstreamConnectoidsByAccessNode.get(path.get(path.size() - 1).getDownstreamVertex()),
            pathOptions.downstreamEntryZoneOf, pathOptions.mode);
      }
    }
    data.getProfiler().registerProcessedLegSegments(data.getPathOptions().size(), validPathsFound);
  }

  /**
   * Factory method
   *
   * @param aStarExecutor that has run, whose kept path options this executor applies
   * @param isCreatedTransferZone true for a transfer zone the zoning reader created
   * @param attachGtfsStopToTransferZone attaches a GTFS stop, by its id, to another transfer zone, as the zoning reader
   *                                     attaches a stop to a zone it matches, the mapping following
   * @return created instance
   */
  public static AcyclicPtLegSegmentExecutor create(
      AStarPtLegSegmentBatchExecutorService aStarExecutor,
      Predicate<TransferZone> isCreatedTransferZone,
      BiConsumer<String, TransferZone> attachGtfsStopToTransferZone) {
    return new AcyclicPtLegSegmentExecutor(
        aStarExecutor.createAcyclicPtLegSegmentExecutionData(), isCreatedTransferZone, attachGtfsStopToTransferZone);
  }

  /**
   * Choose the access node of each GTFS stop of the path options by the routes through it, then apply the path options
   */
  public void execute() {
    if (data.getPathOptions().isEmpty()) {
      return;
    }
    applyPathOptions(GtfsStopAccessNodeChoice.chooseAccessNodes(createLegSegmentSequences()));
  }
}
