package org.goplanit.gtfs.parallel;

import org.goplanit.algorithms.shortest.ShortestPathAStar;
import org.goplanit.algorithms.shortest.ShortestPathResult;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.diagnostics.GtfsIssueDisposition;
import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityIssue;
import org.goplanit.network.layer.service.ServiceLegSegmentImpl;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.graph.directed.EdgeSegment;
import org.goplanit.utils.misc.IterableUtils;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.ServiceNetworkLayer;
import org.goplanit.utils.network.layer.macroscopic.MacroscopicLinkSegment;
import org.goplanit.utils.network.layer.physical.Node;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.path.SimpleDirectedPath;
import org.goplanit.utils.path.SimpleDirectedPathFactoryImpl;
import org.goplanit.utils.path.SimpleDirectedPathImpl;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;
import org.goplanit.utils.zoning.TransferZone;

import java.util.*;
import java.util.concurrent.*;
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
 * choice depends on earlier choices: a GTFS stop already mapped to a physical node by an earlier leg segment limits
 * the access nodes of the later ones to that node.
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

  /**
   * What the parallel search found for one service leg segment, before any choice depending on another leg segment:
   * its mode and GTFS stops, the connectoids of each stop's transfer zone by access node, and the shortest paths
   * between each pair of access nodes. Applying it in submission order chooses the path
   */
  private static final class LegSegmentPathOptions {
    final ServiceNetworkLayer layer;
    final ServiceLegSegmentImpl legSegment;
    final Mode mode;
    final String gtfsStopIdUpstream;
    final String gtfsStopIdDownstream;
    final TransferZone transferZoneUpstream;
    final TransferZone transferZoneDownstream;

    /** the connectoids of the upstream transfer zone by access node, in the order of the access nodes */
    final SortedMap<DirectedVertex, List<TransferConnectoid>> upstreamConnectoidsByAccessNode = new TreeMap<>();

    /** the connectoids of the downstream transfer zone by access node, in the order of the access nodes */
    final SortedMap<DirectedVertex, List<TransferConnectoid>> downstreamConnectoidsByAccessNode = new TreeMap<>();

    /** the paths found by upstream access node, then downstream access node; none when no path is searched */
    final Map<DirectedVertex, Map<DirectedVertex, Collection<SimpleDirectedPath>>> pathsByAccessNodes =
        new HashMap<>();

    /**
     * Constructor
     *
     * @param layer the leg segment belongs to
     * @param legSegment to find a path for
     * @param mode the leg segment is carried by
     * @param gtfsStopIdUpstream GTFS stop the leg segment departs from
     * @param gtfsStopIdDownstream GTFS stop the leg segment arrives at
     * @param transferZoneUpstream of the upstream GTFS stop, null when it has none
     * @param transferZoneDownstream of the downstream GTFS stop, null when it has none
     */
    LegSegmentPathOptions(
        ServiceNetworkLayer layer,
        ServiceLegSegmentImpl legSegment,
        Mode mode,
        String gtfsStopIdUpstream,
        String gtfsStopIdDownstream,
        TransferZone transferZoneUpstream,
        TransferZone transferZoneDownstream) {
      this.layer = layer;
      this.legSegment = legSegment;
      this.mode = mode;
      this.gtfsStopIdUpstream = gtfsStopIdUpstream;
      this.gtfsStopIdDownstream = gtfsStopIdDownstream;
      this.transferZoneUpstream = transferZoneUpstream;
      this.transferZoneDownstream = transferZoneDownstream;
    }
  }

  private static final Logger LOGGER = Logger.getLogger(AStarPtLegSegmentBatchExecutorService.class.getCanonicalName());

  /* default batch size set to 1024 */
  private static final int DEFAULT_BATCH_SIZE = 1024;

  /** default threads is one less than available processors or 1 if that is 0*/
  private static final int DEFAULT_NUM_THREADS = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);

  /**
   * subtype an unreachable endpoint is reported within when the stop behind it was one the run kept, this being the
   * only such subtype not named after the issue the stop was let go for, there being none
   */
  private static final String ENDPOINT_STOP_RETAINED_SUBTYPE = "STOP_RETAINED";

  /**
   * Collect whichever of the two issues sits nearest to being by design, absent issues not competing
   *
   * @param current best so far, may be null
   * @param candidate to weigh against it, may be null
   * @return the nearer of the two, null only when both are
   */
  private static GtfsEntityIssue nearestToByDesign(final GtfsEntityIssue current, final GtfsEntityIssue candidate) {
    if (candidate == null) {
      return current;
    }
    if (current == null) {
      return candidate;
    }
    /* dispositions are declared from the most deliberate to the least, so the earlier of the two decides */
    return candidate.getDisposition().ordinal() < current.getDisposition().ordinal() ? candidate : current;
  }

  /**
   * Find the access nodes a GTFS stop may still use, in their order: when an earlier leg segment mapped the GTFS
   * stop's service node to a physical node, only the access nodes matching that node, otherwise all of them. Only the
   * thread applying the choices calls it, as it reads what earlier choices set
   *
   * @param connectoidsByAccessNode of the GTFS stop's transfer zone
   * @param gtfsStopServiceNode the GTFS stop is represented by
   * @return the access nodes left, none when the leg segment is lost, which the caller registers as it knows the leg
   * segment and both its GTFS stops
   */
  private static List<DirectedVertex> findAccessNodesMatchingMapping(
          SortedMap<DirectedVertex, List<TransferConnectoid>> connectoidsByAccessNode,
          ServiceNode gtfsStopServiceNode) {
    if (!gtfsStopServiceNode.hasPhysicalParentNodes()) {
      return new ArrayList<>(connectoidsByAccessNode.keySet());
    }
    return connectoidsByAccessNode.keySet().stream()
        .filter(accessNode -> gtfsStopServiceNode.isMappedToPhysicalParentNode((Node) accessNode))
        .collect(Collectors.toList());
  }

  /**
   * Verify whether a connectoid of the given access nodes lets the mode stop at the transfer zone
   *
   * @param connectoidsByAccessNode of the transfer zone
   * @param accessNodes to consider
   * @param transferZone the connectoids give access to
   * @param mode to stop
   * @return true when one does
   */
  private static boolean hasConnectoidAllowingModeToStop(
          Map<DirectedVertex, List<TransferConnectoid>> connectoidsByAccessNode, List<DirectedVertex> accessNodes,
          TransferZone transferZone, Mode mode) {
    boolean defaultModeAllowedIfZoneTypeAbsent = false;
    return accessNodes.stream()
        .flatMap(accessNode -> connectoidsByAccessNode.get(accessNode).stream())
        .anyMatch(connectoid ->
            connectoid.isModeAllowed(transferZone, PT_VEHICLE_STOP, mode, defaultModeAllowedIfZoneTypeAbsent));
  }

  /**
   * contains data shared between threads
   */
  private final AStarBatchExecutionData sharedData;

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
   * Take the batches in the order they were submitted, each once its search is done, and choose and set the path of
   * each of its leg segments in turn, on this thread only, so the choices are made in the same order every run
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
      long validPathsFound = 0;
      for (var pathOptions : batchPathOptions) {
        applyPathOptions(pathOptions);
        if (pathOptions.legSegment.hasPhysicalParentSegments()) {
          validPathsFound++;
        }
      }
      profiler.registerProcessedLegSegments(batchPathOptions.size(), validPathsFound);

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
   */
  private void groupConnectoidsByAccessNode(
          TransferZone transferZone, SortedMap<DirectedVertex, List<TransferConnectoid>> connectoidsByAccessNode) {
    sharedData.getConnectoidsByAccessZone(transferZone).forEach(connectoid ->
        connectoidsByAccessNode.computeIfAbsent(connectoid.getReferenceVertex(), node -> new ArrayList<>())
            .add(connectoid));
  }

  /**
   * Verify whether no transfer zone access nodes are available because the GTFS stop was mapped to a physical access
   * node that none of its transfer zone's connectoids provide access at, rather than because the transfer zone has no
   * connectoids at all
   *
   * @param transferZone of the GTFS stop
   * @param gtfsStopServiceNode the GTFS stop is represented by
   * @param accessNodes left for the GTFS stop
   * @return true when the transfer zone has connectoids, just not at the mapped physical access node
   */
  private boolean isAccessNodeMismatch(
          TransferZone transferZone, ServiceNode gtfsStopServiceNode, List<DirectedVertex> accessNodes) {
    return accessNodes.isEmpty() && gtfsStopServiceNode.hasPhysicalParentNodes()
            && !sharedData.getConnectoidsByAccessZone(transferZone).isEmpty();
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

    groupConnectoidsByAccessNode(pathOptions.transferZoneUpstream, pathOptions.upstreamConnectoidsByAccessNode);
    groupConnectoidsByAccessNode(pathOptions.transferZoneDownstream, pathOptions.downstreamConnectoidsByAccessNode);
    if (pathOptions.upstreamConnectoidsByAccessNode.isEmpty() ||
        pathOptions.downstreamConnectoidsByAccessNode.isEmpty() || !input.layer.supports(pathOptions.mode)) {
      return pathOptions;
    }

    // thread safe access
    var shortestPathAlgo = sharedData.getShortestPathAlgoForCurrentThread(pathOptions.mode);
    pathOptions.upstreamConnectoidsByAccessNode.forEach((upstreamAccessNode, upstreamConnectoids) ->
        pathOptions.downstreamConnectoidsByAccessNode.forEach((downstreamAccessNode, downstreamConnectoids) ->
            pathOptions.pathsByAccessNodes.computeIfAbsent(upstreamAccessNode, node -> new HashMap<>()).put(
                downstreamAccessNode,
                createShortestPathsBetweenAccessNodes(
                    pathOptions.mode,
                    upstreamConnectoids,
                    pathOptions.transferZoneUpstream,
                    downstreamConnectoids,
                    pathOptions.transferZoneDownstream,
                    shortestPathAlgo))));
    return pathOptions;
  }

  /**
   * Register a reason a service leg segment could not be mapped to the physical network. The segment is recorded
   * under the GTFS stops it runs between, as that identifies it on the GTFS side, not its own leg segment id. Mode and
   * endpoints may be absent, as some of these issues record exactly that, in which case the absence is stated, not
   * omitted
   *
   * @param issue to register
   * @param gtfsStopIdUpstream GTFS stop the leg segment departs from
   * @param gtfsStopIdDownstream GTFS stop the leg segment arrives at
   * @param mode the leg segment was to be carried by, may be null
   * @param transferZoneUpstream the upstream endpoint was to be reached through, may be null
   * @param transferZoneDownstream the downstream endpoint was to be reached through, may be null
   */
  private void registerLegSegmentIssue(
      final GtfsPlanitEntityIssue issue,
      final String gtfsStopIdUpstream, final String gtfsStopIdDownstream,
      final Mode mode,
      final TransferZone transferZoneUpstream, final TransferZone transferZoneDownstream) {
    registerLegSegmentIssue(
            issue, null, null, gtfsStopIdUpstream, gtfsStopIdDownstream, mode,
            transferZoneUpstream, transferZoneDownstream);
  }

  /**
   * Register an issue that befell a service leg segment, within the subdivision it arose in
   *
   * @param issue encountered
   * @param subType the occurrence arose within, may be null when it could not be established
   * @param disposition the occurrence carries, may be null to fall back on what the issue declares
   * @param gtfsStopIdUpstream GTFS stop id of the upstream endpoint
   * @param gtfsStopIdDownstream GTFS stop id of the downstream endpoint
   * @param mode the leg segment was to be carried by, may be null
   * @param transferZoneUpstream the upstream endpoint was to be reached through, may be null
   * @param transferZoneDownstream the downstream endpoint was to be reached through, may be null
   */
  private void registerLegSegmentIssue(
      final GtfsPlanitEntityIssue issue, final String subType, final GtfsIssueDisposition disposition,
      final String gtfsStopIdUpstream, final String gtfsStopIdDownstream,
      final Mode mode,
      final TransferZone transferZoneUpstream, final TransferZone transferZoneDownstream) {
    sharedData.getProfiler().getPlanitEntityDiagnostics().registerIssueWithSubType(
            issue,
            String.format("%s->%s", gtfsStopIdUpstream, gtfsStopIdDownstream),
            subType,
            disposition != null ? disposition : issue.getDisposition(),
            mode != null ? mode.getName() : "none",
            transferZoneUpstream != null ? transferZoneUpstream.getIdsAsString() : "none",
            transferZoneDownstream != null ? transferZoneDownstream.getIdsAsString() : "none");
  }

  /**
   * Determine what to attribute an unreachable endpoint to: what the stop behind it was already discarded for, if it
   * was, and otherwise the fact that it was not.
   * <p>
   * Both endpoints can be unreachable at once and for different reasons, yet the segment is lost only once and so
   * stands in one subdivision. The reason nearest to the run's own choosing decides: a segment with an endpoint rightly
   * outside what was asked for would have been unreachable whatever the parser did, so counting it against the parser
   * because of its other endpoint would overstate what is left to fix
   * </p>
   *
   * @param gtfsStopIdUpstream GTFS stop id of the upstream endpoint
   * @param transferZoneUpstream the upstream endpoint was to be reached through, may be null
   * @param gtfsStopIdDownstream GTFS stop id of the downstream endpoint
   * @param transferZoneDownstream the downstream endpoint was to be reached through, may be null
   * @return issue the stop was discarded for, null where it was one the run kept
   */
  private GtfsEntityIssue determineUnreachableEndpointCause(
      final String gtfsStopIdUpstream, final TransferZone transferZoneUpstream,
      final String gtfsStopIdDownstream, final TransferZone transferZoneDownstream) {
    var discardIssueOf = sharedData.getGtfsStopIdToDiscardIssueMapping();

    GtfsEntityIssue determining = null;
    if (transferZoneUpstream == null) {
      determining = nearestToByDesign(determining, discardIssueOf.apply(gtfsStopIdUpstream));
    }
    if (transferZoneDownstream == null) {
      determining = nearestToByDesign(determining, discardIssueOf.apply(gtfsStopIdDownstream));
    }
    return determining;
  }

  /**
   * Choose the path of one service leg segment from the options the parallel search found and set it, or register why
   * there is none. Only the thread applying the batches in submission order calls it, as the choice reads what the
   * choices before it set.
   * <p>
   * A GTFS stop already mapped to a physical node by an earlier leg segment limits the access nodes considered to that
   * node. Several paths can remain, as the transfer zone of a GTFS stop may represent several stops and service nodes,
   * which happens for consecutive train stations with platforms having tracks on both sides, e.g., Redfern and Central,
   * or platforms stacked on top of each other. The shortest is chosen, which most likely avoids crossing paths over
   * switches; a wrong platform or track may still be chosen, which matters little. Between paths of equal length the
   * first found wins, the access nodes taken in their order, so the choice is the same every run. A later leg segment
   * generating the same paths is then matched to the remaining one through the limit on access nodes.
   * </p>
   *
   * @param pathOptions found for the leg segment by the parallel search
   */
  private void applyPathOptions(LegSegmentPathOptions pathOptions) {
    var mode = pathOptions.mode;
    var gtfsStopIdUpstream = pathOptions.gtfsStopIdUpstream;
    var gtfsStopIdDownstream = pathOptions.gtfsStopIdDownstream;
    var transferZoneUpstream = pathOptions.transferZoneUpstream;
    var transferZoneDownstream = pathOptions.transferZoneDownstream;
    if(transferZoneUpstream==null || transferZoneDownstream == null){
      /* likely no mapping found for stops due to physical network not being close enough, i.e.,
       * routes/legs/nodes fall outside bounding box of physical network we are mapping to */
      var endpointCause = determineUnreachableEndpointCause(
              gtfsStopIdUpstream, transferZoneUpstream, gtfsStopIdDownstream, transferZoneDownstream);
      registerLegSegmentIssue(GtfsPlanitEntityIssue.LEG_SEGMENT_STOP_WITHOUT_TRANSFER_ZONE,
              endpointCause != null ? endpointCause.name() : ENDPOINT_STOP_RETAINED_SUBTYPE,
              /* the loss belongs to whatever befell the stop, so it says of the parser exactly what that did */
              endpointCause != null ? endpointCause.getDisposition() : null,
              gtfsStopIdUpstream, gtfsStopIdDownstream, mode, transferZoneUpstream, transferZoneDownstream);
      return;
    }

    /* link service node to transfer zone access nodes (which are physical nodes) */
    var upstreamServiceNode = pathOptions.legSegment.getUpstreamServiceNode();
    var downstreamServiceNode = pathOptions.legSegment.getDownstreamServiceNode();
    var upstreamAccessNodes =
        findAccessNodesMatchingMapping(pathOptions.upstreamConnectoidsByAccessNode, upstreamServiceNode);
    var downstreamAccessNodes =
        findAccessNodesMatchingMapping(pathOptions.downstreamConnectoidsByAccessNode, downstreamServiceNode);
    if(upstreamAccessNodes.isEmpty() || downstreamAccessNodes.isEmpty()){
      /* distinguish a GTFS stop that was mapped to an incorrect physical access node upon an earlier path search from
       * an endpoint that has no access connectoid at all */
      boolean accessNodeMismatch =
              isAccessNodeMismatch(transferZoneUpstream, upstreamServiceNode, upstreamAccessNodes) ||
              isAccessNodeMismatch(transferZoneDownstream, downstreamServiceNode, downstreamAccessNodes);
      registerLegSegmentIssue(
              accessNodeMismatch
                      ? GtfsPlanitEntityIssue.LEG_SEGMENT_ENDPOINT_ACCESS_NODE_MISMATCH
                      : GtfsPlanitEntityIssue.LEG_SEGMENT_ENDPOINT_WITHOUT_ACCESS_CONNECTOID,
              gtfsStopIdUpstream, gtfsStopIdDownstream, mode, transferZoneUpstream, transferZoneDownstream);
      return;
    }

    if (!pathOptions.layer.supports(mode)) {
      registerLegSegmentIssue(
          GtfsPlanitEntityIssue.LEG_SEGMENT_MODE_NOT_ON_LAYER,
          gtfsStopIdUpstream, gtfsStopIdDownstream, mode, transferZoneUpstream, transferZoneDownstream);
      return;
    }

    /* both endpoints must retain a mode compatible connectoid, a single unreachable endpoint leaving no path to find */
    if (!hasConnectoidAllowingModeToStop(
            pathOptions.upstreamConnectoidsByAccessNode, upstreamAccessNodes, transferZoneUpstream, mode) ||
        !hasConnectoidAllowingModeToStop(
            pathOptions.downstreamConnectoidsByAccessNode, downstreamAccessNodes, transferZoneDownstream, mode)) {
      registerLegSegmentIssue(GtfsPlanitEntityIssue.LEG_SEGMENT_ENDPOINT_WITHOUT_ACCESS_CONNECTOID,
              gtfsStopIdUpstream, gtfsStopIdDownstream, mode, transferZoneUpstream, transferZoneDownstream);
      return;
    }

    /* the paths of the access nodes left, in the order of the access nodes */
    final List<SimpleDirectedPath> allLegSegmentPathOptions = new ArrayList<>();
    for (var upstreamAccessNode : upstreamAccessNodes) {
      var pathsByDownstreamAccessNode = pathOptions.pathsByAccessNodes.getOrDefault(upstreamAccessNode, Map.of());
      for (var downstreamAccessNode : downstreamAccessNodes) {
        allLegSegmentPathOptions.addAll(pathsByDownstreamAccessNode.getOrDefault(downstreamAccessNode, List.of()));
      }
    }

    // when no options are found but connectoids support current mode, issue a warning
    if (allLegSegmentPathOptions.isEmpty()) {
      registerLegSegmentIssue(GtfsPlanitEntityIssue.LEG_SEGMENT_NO_ELIGIBLE_PHYSICAL_PATH,
              gtfsStopIdUpstream, gtfsStopIdDownstream, mode, transferZoneUpstream, transferZoneDownstream);
      return;
    }

    if (allLegSegmentPathOptions.size() > 1) {
      LOGGER.fine(String.format("Multiple paths possible between two GTFS stops (%s, %s) for mode %s, due to GTFS " +
                      "stop having multiple possible access points to physical network, e.g.," +
                      " train platform, choosing the shortest",
              gtfsStopIdUpstream, gtfsStopIdDownstream, mode.getName()));
    }
    /* the first of equally short paths, as Stream#min keeps the first of equals */
    var chosenPath = allLegSegmentPathOptions.stream()
        .min(Comparator.comparingDouble(SimpleDirectedPath::computeLengthKm))
        .get();

    /* now attach the link segments to the service leg segment based on the found path */
    pathOptions.legSegment.setPhysicalParentSegments(IterableUtils.toTypeCastList(chosenPath));
  }

  /**
   * Find shortest paths between access nodes taking access link segments into account
   * todo: add access type for each entry as it matters if we are dealing with pt vehicle access or traveller access for
   *   example. Otherwise we are computing too many paths.
   *
   * @param mode to consider
   * @param upstreamAccessNodeConnectoids origin connectoids
   * @param tzUpstream origin transfer zone
   * @param downstreamAccessNodeConnectoids destination connectoids
   * @param tzDownstream destination transfer zone
   * @param shortestPathAlgo algo to use
   * @return found paths
   */
  private Collection<SimpleDirectedPath> createShortestPathsBetweenAccessNodes(
          Mode mode,
          List<TransferConnectoid> upstreamAccessNodeConnectoids,
          TransferZone tzUpstream,
          List<TransferConnectoid> downstreamAccessNodeConnectoids,
          TransferZone tzDownstream,
          ShortestPathAStar shortestPathAlgo) {

    List<SimpleDirectedPath> createdPaths = new LinkedList<>();
    boolean defaultModeAllowedIfZoneTypeAbsent = false;
    for(var upstreamConnectoid : upstreamAccessNodeConnectoids) {
      if (!upstreamConnectoid.isModeAllowed(tzUpstream, PT_VEHICLE_STOP, mode, defaultModeAllowedIfZoneTypeAbsent)) {
        continue;
      }
      var upstreamAccessEntry =
          upstreamConnectoid.getAsDirectedAccessZoneEntry(tzUpstream, PT_VEHICLE_STOP);
      for(var upstreamAccessSegment : upstreamAccessEntry.getAccessLinkSegments()) {
        if (!((MacroscopicLinkSegment)upstreamAccessSegment).isModeAllowed(mode)) {
          continue;
        }
        for(var downstreamConnectoid : downstreamAccessNodeConnectoids) {
          if (!downstreamConnectoid.isModeAllowed(
              tzDownstream, PT_VEHICLE_STOP, mode, defaultModeAllowedIfZoneTypeAbsent)) {
            continue;
          }
          var downstreamAccessEntry =
              downstreamConnectoid.getAsDirectedAccessZoneEntry(tzDownstream, PT_VEHICLE_STOP);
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
              boolean banInitialUTurn = !(mode.hasPhysicalFeatures() && !mode.isRoadMode());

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
              createdPaths.add(foundPath);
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
   */
  private AStarPtLegSegmentBatchExecutorService(AStarBatchExecutionData sharedData){
    this.sharedData = sharedData;
  }

  /** factory method
   *
   * @param sharedData to use
   * @return created instance
   */
  public static AStarPtLegSegmentBatchExecutorService create(AStarBatchExecutionData sharedData){
    return new AStarPtLegSegmentBatchExecutorService(sharedData);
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
