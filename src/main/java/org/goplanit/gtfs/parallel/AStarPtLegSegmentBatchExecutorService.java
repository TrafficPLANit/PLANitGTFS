package org.goplanit.gtfs.parallel;

import org.goplanit.algorithms.shortest.ShortestPathAStar;
import org.goplanit.algorithms.shortest.ShortestPathResult;
import org.goplanit.algorithms.shortest.ShortestPathBreadthFirstUtils;
import org.goplanit.gtfs.converter.intermodal.AcyclicPtLegSegmentExecutionData;
import org.goplanit.gtfs.converter.intermodal.AcyclicPtLegSegmentExecutor;
import org.goplanit.network.layer.service.ServiceLegSegmentImpl;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.graph.directed.EdgeSegment;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.ServiceNetworkLayer;
import org.goplanit.utils.network.layer.macroscopic.MacroscopicLinkSegment;
import org.goplanit.utils.network.layer.physical.LinkSegment;
import org.goplanit.utils.path.SimpleDirectedPath;
import org.goplanit.utils.path.SimpleDirectedPathFactoryImpl;
import org.goplanit.utils.path.SimpleDirectedPathImpl;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;
import org.goplanit.utils.zoning.TransferZone;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static org.goplanit.utils.zoning.connectoid.ZoneConnectoidType.PT_VEHICLE_STOP;

/**
 * Executes A* star shortest path search in threaded batch mode between Service Network Leg Segments in the desired
 * number of threads and batch size. Populated physical parent leg segments in each service leg segment as a result
 * <p>
 * The work runs in two parts. The batches run in parallel and find, for each leg segment, the shortest paths between
 * every pair of access nodes of its two GTFS stops, reading nothing another leg segment changes. One thread then takes
 * the batches in the order they were submitted and, leg segment by leg segment, chooses the path and sets it. The
 * choice depends on earlier choices: a GTFS stop already mapped to a physical node by an earlier leg segment limits the
 * access nodes of the later ones to that node. The leg segments of the modes the caller gives are not applied here:
 * their path options are kept, in submission order, for {@link AcyclicPtLegSegmentExecutor}, whose GTFS stops take
 * their access node from the routes through them before their paths are chosen and set the same way.
 * </p>
 * <p>
 * It exists in this form so that a run gives the same result every time, whatever order the threads finish in, while
 * the shortest path searches, nearly all of the work, stay parallel. Choosing inside the threads made the result
 * depend on which thread first reached a GTFS stop with several access nodes, such as a platform with tracks on either
 * side, and so which connectoids ended up used.
 * </p>
 * <p>
 * The source the comments cite: [3] https://docs.oracle.com/javase/8/docs/api/java/util/concurrent/ExecutorService.html
 * </p>
 */
public final class AStarPtLegSegmentBatchExecutorService {

  /**
   * Inputs to a single A* shortest path search for a given service leg segment which will be executed in batches
   * per thread
   */
  private static final class AStarLegSegmentCallInput {
    final ServiceNetworkLayer layer;
    final ServiceLegSegmentImpl seg;

    /**
     * Constructor
     *
     * @param layer the leg segment belongs to
     * @param seg the leg segment to find a path for
     */
    AStarLegSegmentCallInput(ServiceNetworkLayer layer, ServiceLegSegmentImpl seg) {
      this.layer = layer;
      this.seg = seg;
    }

  }

  private static final Logger LOGGER = Logger.getLogger(AStarPtLegSegmentBatchExecutorService.class.getCanonicalName());

  /* default batch size set to 1024 */
  private static final int DEFAULT_BATCH_SIZE = 1024;

  /** default threads is one less than available processors or 1 if that is 0*/
  private static final int DEFAULT_NUM_THREADS = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);

  /**
   * The path of a leg that would turn back at the stop it leaves: the U-turn found, or the way round, whichever is
   * closer in length to the distance the feed gives between the two stops, see
   * {@link ShortestPathBreadthFirstUtils#replaceByShortestConnectionForModeIfCloserToTarget}
   * <p>
   * The search bans turning back at the stop for a mode that may not, yet where the next stop's access link segment
   * leaves the stop's node, the search ends where it starts and the banned link segment is appended after it. Only the
   * feed can tell whether the vehicle turns there or drives round: buses do both, driving round a block more often than
   * turning at the stop. Without a distance the way round is taken, as most such trips drive round; at a dead end
   * there is no way round and the U-turn stays. The way round runs from the stop's access link segment without turning
   * back anywhere, as it often comes back along the road the stop is on.
   * </p>
   *
   * @param uTurnPath the path found, the next stop's access link segment alone
   * @param stopAccessSegment the access link segment of the stop the leg leaves
   * @param nextStopAccessSegment the next stop's access link segment, leaving the stop's node
   * @param mode of the leg
   * @param shapeDistTraveledMeters the distance the feed gives between the two stops, null where it gives none
   * @return the path to keep
   */
  private static SimpleDirectedPath findUTurnOrWayRound(
      final SimpleDirectedPath uTurnPath,
      final EdgeSegment stopAccessSegment,
      final EdgeSegment nextStopAccessSegment,
      final Mode mode,
      final Double shapeDistTraveledMeters) {
    return ShortestPathBreadthFirstUtils.replaceByShortestConnectionForModeIfCloserToTarget(
        uTurnPath, (LinkSegment) stopAccessSegment, (LinkSegment) nextStopAccessSegment, mode,
        shapeDistTraveledMeters);
  }

  /**
   * contains data shared between threads
   */
  private final AStarBatchExecutionData sharedData;

  /**
   * the modes whose GTFS stops take their access node from the routes through them, see
   * {@link AcyclicPtLegSegmentExecutor}; the leg segments of other modes are applied as their batches come in
   */
  private final Predicate<Mode> accessNodeChosenByRoutes;

  /**
   * the path options of the leg segments whose GTFS stops take their access node from the routes through them, in
   * submission order, not applied here but by {@link AcyclicPtLegSegmentExecutor}
   */
  private final List<LegSegmentPathOptions> pathOptionsWithAccessNodeChosenByRoutes = new ArrayList<>();

  /**
   * Construct batches and submit them, in the order of the layers, their legs and their leg segments, while tracking
   * the leg segments submitted via a mutable counter
   * <p>
   * The order of submission is the order the paths are later chosen in, see
   * {@link #applyBatchesInSubmissionOrder(List, long)}. It follows the containers of the service network, which hold
   * the same entities in the same order every run, so the choices are made in the same order every run too.
   * </p>
   *
   * @param batchSize to use
   * @param executor to run the batches on
   * @param mutableLegSegmentCounter counter of the leg segments submitted
   * @return the batches submitted, in the order they were submitted
   */
  private List<Future<List<LegSegmentPathOptions>>> constructAndSubmitBatches(
          int batchSize, ExecutorService executor, long[] mutableLegSegmentCounter) {
    final List<Future<List<LegSegmentPathOptions>>> submittedBatches = new ArrayList<>();
    final List<AStarLegSegmentCallInput> singleBatch = new ArrayList<>(batchSize);

    // ---- produce batches ----
    for (ServiceNetworkLayer layer : sharedData.getServiceNetwork().getTransportLayers()) {
      for (var leg : layer.getLegs()) {

        // leg.forEachSegment(...) is callback-based, so we fill & flush batches from inside
        leg.forEachSegment(seg0 -> {
          ServiceLegSegmentImpl seg = (ServiceLegSegmentImpl) seg0;
          singleBatch.add(new AStarLegSegmentCallInput(layer, seg));
          ++mutableLegSegmentCounter[0];

          if (singleBatch.size() >= batchSize) {
            final List<AStarLegSegmentCallInput> toSubmit = new ArrayList<>(singleBatch);
            singleBatch.clear();
            submittedBatches.add(executor.submit(() -> processBatch(toSubmit)));
          }
        });
      }
    }

    // leftover last batch
    if (!singleBatch.isEmpty()) {
      final List<AStarLegSegmentCallInput> toSubmit = new ArrayList<>(singleBatch);
      singleBatch.clear();
      submittedBatches.add(executor.submit(() -> processBatch(toSubmit)));
    }

    return submittedBatches;
  }

  /**
   * Whether a leg segment's GTFS stops take their access node from the routes through them, see
   * {@link AcyclicPtLegSegmentExecutor}: a leg segment of a mode the caller gave for it, with paths found
   *
   * @param pathOptions found for the leg segment by the parallel search
   * @return true when so
   */
  private boolean isAccessNodeChosenByRoutes(LegSegmentPathOptions pathOptions) {
    return pathOptions.mode != null && accessNodeChosenByRoutes.test(pathOptions.mode) &&
        !pathOptions.pathsByAccessNodes.isEmpty();
  }

  /**
   * Take the batches in the order they were submitted, each once its search is done, and choose and set the path of
   * each of its leg segments in turn, on this thread only, so the choices are made in the same order every run. The
   * path options of the leg segments whose GTFS stops take their access node from the routes through them are kept
   * instead, in submission order, for {@link AcyclicPtLegSegmentExecutor}
   *
   * @param submittedBatches in the order they were submitted
   * @param totalLegSegments scheduled across those batches, against which progress is reported
   * @throws InterruptedException if error
   * @throws ExecutionException if a batch failed
   */
  private void applyBatchesInSubmissionOrder(
          List<Future<List<LegSegmentPathOptions>>> submittedBatches, long totalLegSegments)
          throws InterruptedException, ExecutionException {
    long nextLogAt = 1_000; // doubling threshold (1k,2k,4k,...)
    var profiler = sharedData.getProfiler();

    for (var submittedBatch : submittedBatches) {
      // blocks until this batch is done, the later ones carrying on meanwhile [3]
      var batchPathOptions = submittedBatch.get();
      long applied = 0;
      long validPathsFound = 0;
      for (var pathOptions : batchPathOptions) {
        if (isAccessNodeChosenByRoutes(pathOptions)) {
          pathOptionsWithAccessNodeChosenByRoutes.add(pathOptions);
          continue;
        }
        pathOptions.apply(
            profiler, sharedData::getConnectoidsByAccessZone, sharedData.getGtfsStopIdToDiscardIssueMapping());
        ++applied;
        if (pathOptions.legSegment.hasPhysicalParentSegments()) {
          validPathsFound++;
        }
      }
      profiler.registerProcessedLegSegments(applied, validPathsFound);

      if (profiler.getProcessedLegSegments() >= nextLogAt) {
        profiler.logProgress(totalLegSegments);
        nextLogAt *= 2;
      }
    }
  }

  /**
   * Find the path options of each leg segment of a batch, within a thread
   *
   * @param batch the batch of inputs to process
   * @return the path options, in the order of the batch
   */
  private List<LegSegmentPathOptions> processBatch(List<AStarLegSegmentCallInput> batch) {
    return batch.stream().map(this::findPathOptions).collect(Collectors.toList());
  }

  /**
   * Group the connectoids of a transfer zone by access node, in the order of the access nodes, as multiple access nodes
   * across more than one connectoid might exist, e.g., train platforms with access on both sides in either direction
   *
   * @param transferZone to use
   * @param connectoidsByAccessNode to add the connectoids to
   * @param entryZoneOf to record the transfer zone as the zone whose access entry each connectoid gives
   */
  private void groupConnectoidsByAccessNode(
          TransferZone transferZone, SortedMap<DirectedVertex, List<TransferConnectoid>> connectoidsByAccessNode,
          Map<TransferConnectoid, TransferZone> entryZoneOf) {
    sharedData.getConnectoidsByAccessZone(transferZone).forEach(connectoid -> {
      connectoidsByAccessNode.computeIfAbsent(connectoid.getReferenceVertex(), node -> new ArrayList<>())
          .add(connectoid);
      entryZoneOf.put(connectoid, transferZone);
    });
  }

  /**
   * Add to the connectoids of a GTFS stop's transfer zone, by access node, the vehicle stop connectoids allowing the
   * mode of the other transfer zones near the stop, found as the zoning reader finds the zones it may match the stop
   * to, see {@link AStarBatchExecutionData#findTransferZonesNearGtfsStop(String)}, each with its own zone's access
   * entry, in the order of the zones' ids
   * <p>
   * Why: the zoning reader matches a stop to one transfer zone, by platform code, link or distance, and the zone may
   * have no connectoid on the track its trains use, while an OSM platform beside it does. For example, a GTFS platform
   * matched to an island platform whose two connectoids are on the tracks of other lines can take the connectoid of
   * the platform across, the routes through the stop then choosing the one their trains run on.
   * </p>

   * @param gtfsStopId of the stop
   * @param transferZone of the stop
   * @param mode of the leg segment
   * @param connectoidsByAccessNode to add the connectoids to
   * @param entryZoneOf to record each added connectoid's zone, a connectoid of the stop's own zone keeping it
   */
  private void groupNearbyConnectoidsByAccessNode(
      String gtfsStopId,
      TransferZone transferZone,
      Mode mode,
      SortedMap<DirectedVertex, List<TransferConnectoid>> connectoidsByAccessNode,
      Map<TransferConnectoid, TransferZone> entryZoneOf) {
    boolean defaultModeAllowedIfZoneTypeAbsent = false;
    var nearbyZones = new ArrayList<>(sharedData.findTransferZonesNearGtfsStop(gtfsStopId));
    nearbyZones.sort(Comparator.comparingLong(TransferZone::getId));
    for (var nearbyZone : nearbyZones) {
      if (nearbyZone.equals(transferZone)) {
        continue;
      }
      for (var connectoid : sharedData.getConnectoidsByAccessZone(nearbyZone)) {
        if (entryZoneOf.containsKey(connectoid) ||
            !connectoid.isModeAllowed(nearbyZone, PT_VEHICLE_STOP, mode, defaultModeAllowedIfZoneTypeAbsent)) {
          continue;
        }
        connectoidsByAccessNode.computeIfAbsent(connectoid.getReferenceVertex(), node -> new ArrayList<>())
            .add(connectoid);
        entryZoneOf.put(connectoid, nearbyZone);
      }
    }
  }

  /**
   * Find what the path of one service leg segment depends on, without reading or changing anything another leg
   * segment's choice changes: its mode and GTFS stops, the connectoids of each stop's transfer zone by access node, and
   * the shortest paths between every pair of access nodes. Runs within the threads of the batches.
   * <p>
   * The paths of every pair of access nodes are searched, also of access nodes an earlier choice will rule out, as
   * which those are is only known when the choices are made in order. That costs a few searches more for GTFS stops
   * with several access nodes, mostly train platforms; most GTFS stops have one.
   * </p>
   *
   * @param input the leg segment with its layer
   * @return the path options, to be applied in submission order
   */
  private LegSegmentPathOptions findPathOptions(AStarLegSegmentCallInput input) {
    var legSegment = input.seg;
    var gtfsStopIdUpstream = sharedData.getServiceNodeToGtfsStopIdMapping().apply(legSegment.getUpstreamServiceNode());
    var gtfsStopIdDownstream =
        sharedData.getServiceNodeToGtfsStopIdMapping().apply(legSegment.getDownstreamServiceNode());
    var stopIdToTransferZoneMapping = sharedData.getGtfsStopIdToTransferZoneMapping();
    var pathOptions = new LegSegmentPathOptions(
        input.layer,
        legSegment,
        sharedData.getExpectedModeForServiceLeg(legSegment.getParent()),
        gtfsStopIdUpstream,
        gtfsStopIdDownstream,
        stopIdToTransferZoneMapping.apply(gtfsStopIdUpstream),
        stopIdToTransferZoneMapping.apply(gtfsStopIdDownstream));
    if (pathOptions.transferZoneUpstream == null || pathOptions.transferZoneDownstream == null) {
      return pathOptions;
    }

    groupConnectoidsByAccessNode(pathOptions.transferZoneUpstream, pathOptions.upstreamConnectoidsByAccessNode,
        pathOptions.upstreamEntryZoneOf);
    groupConnectoidsByAccessNode(pathOptions.transferZoneDownstream, pathOptions.downstreamConnectoidsByAccessNode,
        pathOptions.downstreamEntryZoneOf);
    if (pathOptions.mode != null && accessNodeChosenByRoutes.test(pathOptions.mode)) {
      groupNearbyConnectoidsByAccessNode(gtfsStopIdUpstream, pathOptions.transferZoneUpstream, pathOptions.mode,
          pathOptions.upstreamConnectoidsByAccessNode, pathOptions.upstreamEntryZoneOf);
      groupNearbyConnectoidsByAccessNode(gtfsStopIdDownstream, pathOptions.transferZoneDownstream, pathOptions.mode,
          pathOptions.downstreamConnectoidsByAccessNode, pathOptions.downstreamEntryZoneOf);
    }
    if (pathOptions.upstreamConnectoidsByAccessNode.isEmpty() ||
        pathOptions.downstreamConnectoidsByAccessNode.isEmpty() || !input.layer.supports(pathOptions.mode)) {
      return pathOptions;
    }

    // thread safe access
    var shortestPathAlgo = sharedData.getShortestPathAlgoForCurrentThread(pathOptions.mode);
    var shapeDistTraveledMeters = sharedData.getShapeDistTraveledMeters(legSegment);
    pathOptions.upstreamConnectoidsByAccessNode.forEach((upstreamAccessNode, upstreamConnectoids) ->
        pathOptions.downstreamConnectoidsByAccessNode.forEach((downstreamAccessNode, downstreamConnectoids) ->
            pathOptions.pathsByAccessNodes.computeIfAbsent(upstreamAccessNode, node -> new HashMap<>()).put(
                downstreamAccessNode,
                createShortestPathsBetweenAccessNodes(
                    pathOptions.mode,
                    upstreamConnectoids,
                    pathOptions.upstreamEntryZoneOf::get,
                    downstreamConnectoids,
                    pathOptions.downstreamEntryZoneOf::get,
                    shapeDistTraveledMeters,
                    shortestPathAlgo))));
    return pathOptions;
  }

  /**
   * Find shortest paths between access nodes taking access link segments into account
   * todo: add access type for each entry as it matters if we are dealing with pt vehicle access or traveller access for
   *   example. Otherwise we are computing too many paths.
   *
   * @param mode to consider
   * @param upstreamAccessNodeConnectoids origin connectoids
   * @param upstreamEntryZoneOf the zone whose access entry each origin connectoid gives
   * @param downstreamAccessNodeConnectoids destination connectoids
   * @param downstreamEntryZoneOf the zone whose access entry each destination connectoid gives
   * @param shapeDistTraveledMeters the distance the feed gives between the two stops, null where it gives none
   * @param shortestPathAlgo algo to use
   * @return found paths
   */
  private Collection<SimpleDirectedPath> createShortestPathsBetweenAccessNodes(
          Mode mode,
          List<TransferConnectoid> upstreamAccessNodeConnectoids,
          Function<TransferConnectoid, TransferZone> upstreamEntryZoneOf,
          List<TransferConnectoid> downstreamAccessNodeConnectoids,
          Function<TransferConnectoid, TransferZone> downstreamEntryZoneOf,
          Double shapeDistTraveledMeters,
          ShortestPathAStar shortestPathAlgo) {

    List<SimpleDirectedPath> createdPaths = new LinkedList<>();
    boolean defaultModeAllowedIfZoneTypeAbsent = false;
    for(var upstreamConnectoid : upstreamAccessNodeConnectoids) {
      var upstreamEntryZone = upstreamEntryZoneOf.apply(upstreamConnectoid);
      if (!upstreamConnectoid.isModeAllowed(
          upstreamEntryZone, PT_VEHICLE_STOP, mode, defaultModeAllowedIfZoneTypeAbsent)) {
        continue;
      }
      var upstreamAccessEntry =
          upstreamConnectoid.getAsDirectedAccessZoneEntry(upstreamEntryZone, PT_VEHICLE_STOP);
      for(var upstreamAccessSegment : upstreamAccessEntry.getAccessLinkSegments()) {
        if (!((MacroscopicLinkSegment)upstreamAccessSegment).isModeAllowed(mode)) {
          continue;
        }
        for(var downstreamConnectoid : downstreamAccessNodeConnectoids) {
          if (!downstreamConnectoid.isModeAllowed(
              downstreamEntryZoneOf.apply(downstreamConnectoid), PT_VEHICLE_STOP, mode,
              defaultModeAllowedIfZoneTypeAbsent)) {
            continue;
          }
          var downstreamAccessEntry =
              downstreamConnectoid.getAsDirectedAccessZoneEntry(
                  downstreamEntryZoneOf.apply(downstreamConnectoid), PT_VEHICLE_STOP);
          for (var downstreamAccessSegment : downstreamAccessEntry.getAccessLinkSegments()) {
            if (!((MacroscopicLinkSegment) downstreamAccessSegment).isModeAllowed(mode)) {
              continue;
            }

            /* find shortest path using the upstream access node/segment and downstream access node/segment
             combinations to ensure that we use both access link segments in the final path we then supplement
             the found path with the two access link segments which we know are mode compatible */
            try {

              /* ban direct u-turn around access link segments, unless it is a water/rail mode where this can be
              acceptable */
              boolean banInitialUTurn = !mode.isRailOrWaterMode();

              // todo if ever we support turn bans, then we must make the below more sophisticated
              Set<EdgeSegment> bannedLinkSegments = new HashSet<>();
              if(upstreamAccessSegment.getOppositeDirectionSegment() != null && banInitialUTurn){
                bannedLinkSegments.add(upstreamAccessSegment.getOppositeDirectionSegment());
              }
              if(downstreamAccessSegment.getOppositeDirectionSegment() != null){
                bannedLinkSegments.add(downstreamAccessSegment.getOppositeDirectionSegment());
              }

              /* execute shortest path */
              ShortestPathResult result = shortestPathAlgo.executeOneToOne(
                  upstreamConnectoid.getReferenceVertex(),
                  downstreamAccessSegment.getUpstreamVertex(),
                  bannedLinkSegments);
              var foundPath = (SimpleDirectedPathImpl) result.createPath(
                  new SimpleDirectedPathFactoryImpl(),
                  upstreamConnectoid.getReferenceVertex(),
                  downstreamAccessSegment.getUpstreamVertex());

              foundPath.append(downstreamAccessSegment);
              if (bannedLinkSegments.contains(downstreamAccessSegment)) {
                /* the next stop's access link segment leaves this stop's node the way the vehicle came */
                createdPaths.add(findUTurnOrWayRound(
                    foundPath, upstreamAccessSegment, downstreamAccessSegment, mode, shapeDistTraveledMeters));
              } else {
                createdPaths.add(foundPath);
              }
              //LOGGER.info(StreamSupport.stream(foundPath.spliterator(), false).map(
              //    e -> e.getParent().getExternalId()).collect(Collectors.joining(", ")));
            } catch (PlanItRunTimeException e) {
              /* when no path can be found this means we have a problem OR in case of multiple access nodes per
              transfer zone, e.g., station platform with tracks on either side it can still be fine. We therefore do
              not report a problem if no path between upstream access node and used downstream access node can be
              found */
            }
          } // downstr segm
        } // downstr connectoid
      } // upstr access segm
    } // upstr connectoid

    /* discard redundant paths, for example an access node with two connectoids having two access link segments:
        o-------->*<--------o
        can result in situation of having two paths generated:
        1. o------->* and
        2. o-------->*------->o
                      <------/
        the second path is created because we require access via upstream node of access link segment, then
        supplementing with the final segment causes a u-turn. This is currently accepted if there is no other way
        to reach the access node (to be revisited), but here it makes no sense as we already have
        a better option. Therefore, we filter such redundant options out and do not use the path.
     */
    var iter = createdPaths.iterator();
    while(iter.hasNext()){
      var currOption = iter.next();
      if(createdPaths.stream().anyMatch(o -> o!=currOption && currOption.containsSubPath(o.iterator()))){
        iter.remove();
      }
    }
    return createdPaths;
  }

  /**
   * Constructor
   * @param sharedData to use
   * @param accessNodeChosenByRoutes the modes whose GTFS stops take their access node from the routes through them
   */
  private AStarPtLegSegmentBatchExecutorService(
      AStarBatchExecutionData sharedData, Predicate<Mode> accessNodeChosenByRoutes){
    this.sharedData = sharedData;
    this.accessNodeChosenByRoutes = accessNodeChosenByRoutes;
  }

  /** factory method
   *
   * @param sharedData to use
   * @param accessNodeChosenByRoutes the modes whose GTFS stops take their access node from the routes through them,
   *                                 their leg segments applied by {@link AcyclicPtLegSegmentExecutor}; the stops of
   *                                 other modes take the access node of their first leg segment
   * @return created instance
   */
  public static AStarPtLegSegmentBatchExecutorService create(
      AStarBatchExecutionData sharedData, Predicate<Mode> accessNodeChosenByRoutes){
    return new AStarPtLegSegmentBatchExecutorService(sharedData, accessNodeChosenByRoutes);
  }

  /**
   * Create the data {@link AcyclicPtLegSegmentExecutor} works on, from what this executor kept once it has run: the
   * path options of the leg segments whose GTFS stops take their access node from the routes through them, the routes'
   * leg segment sequences of the same modes, and what applying a path needs
   *
   * @return the data
   */
  public AcyclicPtLegSegmentExecutionData createAcyclicPtLegSegmentExecutionData() {
    return new AcyclicPtLegSegmentExecutionData(
        pathOptionsWithAccessNodeChosenByRoutes,
        sharedData.getRoutedServices().getLayers().findDistinctLegSegmentSequences(accessNodeChosenByRoutes),
        sharedData.getProfiler(),
        sharedData::getConnectoidsByAccessZone,
        sharedData.getGtfsStopIdToDiscardIssueMapping(),
        sharedData.getGtfsStopIdToTransferZoneMapping());
  }

  /**
   * Execute with default threads (total - 1) and batch size (1024)
   *
   * @throws InterruptedException if error
   * @throws ExecutionException if error
   */
  public void execute() throws InterruptedException, ExecutionException{
    execute(DEFAULT_NUM_THREADS, DEFAULT_BATCH_SIZE);
  }

  /**
   * Execute with given threads and batch size
   *
   * @param threadsToUse to use this many threads
   * @param batchSize this batch size
   * @throws InterruptedException if error
   * @throws ExecutionException if error
   */
  public void execute(int threadsToUse, int batchSize) throws InterruptedException, ExecutionException{

    final ExecutorService exec = Executors.newFixedThreadPool(threadsToUse);

    final long[] legSegmentCounter = new long[] { 0 }; // mutable holder for lambda usage
    try {

      // schedule and trigger the searches
      var submittedBatches = constructAndSubmitBatches(batchSize, exec, legSegmentCounter);
      // choose the paths, in submission order
      applyBatchesInSubmissionOrder(submittedBatches, legSegmentCounter[0]);

    } finally {
      // JDK guidance: shutdown unused executors to reclaim resources [3]
      exec.shutdown();
      // Optional: wait a bit, then shutdownNow if needed
      // exec.awaitTermination(...);
    }
  }

}
