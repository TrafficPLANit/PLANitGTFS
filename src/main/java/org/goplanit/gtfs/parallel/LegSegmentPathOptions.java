package org.goplanit.gtfs.parallel;

import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.diagnostics.GtfsIssueDisposition;
import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityIssue;
import org.goplanit.gtfs.converter.intermodal.GtfsIntegrationProfiler;
import org.goplanit.gtfs.converter.intermodal.AcyclicPtLegSegmentExecutor;
import org.goplanit.network.layer.service.ServiceLegSegmentImpl;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.misc.IterableUtils;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.ServiceNetworkLayer;
import org.goplanit.utils.network.layer.physical.Node;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.path.SimpleDirectedPath;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static org.goplanit.utils.zoning.connectoid.ZoneConnectoidType.PT_VEHICLE_STOP;

/**
 * What the parallel search of {@link AStarPtLegSegmentBatchExecutorService} found for one service leg segment, before
 * any choice depending on another leg segment: its mode and GTFS stops, the connectoids of each stop's transfer zone by
 * access node, and the shortest paths between each pair of access nodes. Applying it in submission order, by that
 * executor or by {@link AcyclicPtLegSegmentExecutor}, chooses the path and sets it.
 * <p>
 * Why: the A* executor applies the leg segments of most modes as their batches come in, while the acyclic executor
 * applies those whose GTFS stops take their access node from the routes through them once that choice is made. Both
 * apply a leg segment the same way, so the way lives here, with what it applies.
 * </p>
 */
public final class LegSegmentPathOptions {

  /** the logger */
  private static final Logger LOGGER = Logger.getLogger(LegSegmentPathOptions.class.getCanonicalName());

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
   * Verify whether a connectoid of the given access nodes lets the mode stop at the zone it gives access to
   *
   * @param connectoidsByAccessNode of the transfer zone
   * @param accessNodes to consider
   * @param entryZoneOf the zone whose access entry each connectoid gives
   * @param mode to stop
   * @return true when one does
   */
  private static boolean hasConnectoidAllowingModeToStop(
          Map<DirectedVertex, List<TransferConnectoid>> connectoidsByAccessNode,
          List<DirectedVertex> accessNodes,
          Function<TransferConnectoid,
              TransferZone> entryZoneOf, Mode mode) {

    boolean defaultModeAllowedIfZoneTypeAbsent = false;
    return accessNodes.stream()
        .flatMap(accessNode -> connectoidsByAccessNode.get(accessNode).stream())
        .anyMatch(connectoid ->
            connectoid.isModeAllowed(
                entryZoneOf.apply(connectoid), PT_VEHICLE_STOP, mode, defaultModeAllowedIfZoneTypeAbsent));
  }

  /**
   * Verify whether no transfer zone access nodes are available because the GTFS stop was mapped to a physical access
   * node that none of its transfer zone's connectoids provide access at, rather than because the transfer zone has no
   * connectoids at all
   *
   * @param connectoidsOfAccessZone the transfer connectoids giving access to a transfer zone
   * @param transferZone of the GTFS stop
   * @param gtfsStopServiceNode the GTFS stop is represented by
   * @param accessNodes left for the GTFS stop
   * @return true when the transfer zone has connectoids, just not at the mapped physical access node
   */
  private static boolean isAccessNodeMismatch(
          Function<TransferZone, Set<TransferConnectoid>> connectoidsOfAccessZone, TransferZone transferZone,
          ServiceNode gtfsStopServiceNode, List<DirectedVertex> accessNodes) {
    return accessNodes.isEmpty() && gtfsStopServiceNode.hasPhysicalParentNodes()
            && !connectoidsOfAccessZone.apply(transferZone).isEmpty();
  }

  /**
   * Register a reason the service leg segment could not be mapped to the physical network. The segment is recorded
   * under the GTFS stops it runs between, as that identifies it on the GTFS side, not its own leg segment id. Mode and
   * endpoints may be absent, as some of these issues record exactly that, in which case the absence is stated, not
   * omitted
   *
   * @param profiler to register the issue with
   * @param issue to register
   */
  private void registerLegSegmentIssue(final GtfsIntegrationProfiler profiler, final GtfsPlanitEntityIssue issue) {
    registerLegSegmentIssue(profiler, issue, null, null);
  }

  /**
   * Register an issue that befell the service leg segment, within the subdivision it arose in
   *
   * @param profiler to register the issue with
   * @param issue encountered
   * @param subType the occurrence arose within, may be null when it could not be established
   * @param disposition the occurrence carries, may be null to fall back on what the issue declares
   */
  private void registerLegSegmentIssue(
      final GtfsIntegrationProfiler profiler,
      final GtfsPlanitEntityIssue issue, final String subType, final GtfsIssueDisposition disposition) {
    profiler.getPlanitEntityDiagnostics().registerIssueWithSubType(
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
   * @param discardIssueOf what a GTFS stop was discarded for by the preceding stages, null where it was not
   * @return issue the stop was discarded for, null where it was one the run kept
   */
  private GtfsEntityIssue determineUnreachableEndpointCause(final Function<String, GtfsEntityIssue> discardIssueOf) {
    GtfsEntityIssue determining = null;
    if (transferZoneUpstream == null) {
      determining = nearestToByDesign(determining, discardIssueOf.apply(gtfsStopIdUpstream));
    }
    if (transferZoneDownstream == null) {
      determining = nearestToByDesign(determining, discardIssueOf.apply(gtfsStopIdDownstream));
    }
    return determining;
  }

  /** the layer the leg segment belongs to */
  public final ServiceNetworkLayer layer;

  /** the leg segment to find a path for */
  public final ServiceLegSegmentImpl legSegment;

  /** the mode the leg segment is carried by, null when not known */
  public final Mode mode;

  /** GTFS stop the leg segment departs from */
  public final String gtfsStopIdUpstream;

  /** GTFS stop the leg segment arrives at */
  public final String gtfsStopIdDownstream;

  /** transfer zone of the upstream GTFS stop, null when it has none */
  public final TransferZone transferZoneUpstream;

  /** transfer zone of the downstream GTFS stop, null when it has none */
  public final TransferZone transferZoneDownstream;

  /** the connectoids of the upstream transfer zone by access node, in the order of the access nodes */
  public final SortedMap<DirectedVertex, List<TransferConnectoid>> upstreamConnectoidsByAccessNode = new TreeMap<>();

  /** the connectoids of the downstream transfer zone by access node, in the order of the access nodes */
  public final SortedMap<DirectedVertex, List<TransferConnectoid>> downstreamConnectoidsByAccessNode = new TreeMap<>();

  /** the zone whose access entry each upstream connectoid is searched with: the upstream transfer zone, or for a
   * connectoid of a transfer zone near the GTFS stop only, that zone */
  public final Map<TransferConnectoid, TransferZone> upstreamEntryZoneOf = new HashMap<>();

  /** the zone whose access entry each downstream connectoid is searched with, see upstreamEntryZoneOf */
  public final Map<TransferConnectoid, TransferZone> downstreamEntryZoneOf = new HashMap<>();

  /** the paths found by upstream access node, then downstream access node; none when no path is searched */
  public final Map<DirectedVertex, Map<DirectedVertex, Collection<SimpleDirectedPath>>> pathsByAccessNodes =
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
  public LegSegmentPathOptions(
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

  /**
   * Reduce these options to the given access node of each GTFS stop, as chosen by the routes through it, removing the
   * stop's other access nodes and their connectoids from them, so applying the options can only take a path between
   * those two
   *
   * @param upstreamAccessNode to reduce the upstream GTFS stop's access nodes to, null to leave them all
   * @param downstreamAccessNode to reduce the downstream GTFS stop's access nodes to, null to leave them all
   */
  public void reduceToAccessNodes(DirectedVertex upstreamAccessNode, DirectedVertex downstreamAccessNode) {
    if (upstreamAccessNode != null) {
      upstreamConnectoidsByAccessNode.keySet().retainAll(Set.of(upstreamAccessNode));
    }
    if (downstreamAccessNode != null) {
      downstreamConnectoidsByAccessNode.keySet().retainAll(Set.of(downstreamAccessNode));
    }
  }

  /**
   * Choose the path of the service leg segment from the options and set it, or register why
   * there is none.
   * <p>
   * A GTFS stop already mapped to a physical node by an earlier leg segment limits the access nodes considered to that
   * node. Several paths can remain, as the transfer zone of a GTFS stop may represent several stops and service nodes,
   * which happens for consecutive train stations with platforms having tracks on both sides, e.g., Redfern and Central,
   * or platforms stacked on top of each other. The shortest is chosen, which most likely avoids crossing paths over
   * switches; a wrong platform or track may still be chosen, which is why the GTFS stops of the modes the A* executor
   * is given have their access node chosen by the routes through them beforehand, see
   * {@link AcyclicPtLegSegmentExecutor}, and have only that one left here. Between paths of equal length the first
   * found wins, the access nodes taken in their order, so the choice is the same every run. A later leg segment
   * generating the same paths is then matched to the remaining one through the limit on access nodes.
   * </p>
   *
   * @param profiler to register issues with
   * @param connectoidsOfAccessZone the transfer connectoids giving access to a transfer zone
   * @param discardIssueOf what a GTFS stop was discarded for by the preceding stages, null where it was not
   */
  public void apply(
      final GtfsIntegrationProfiler profiler,
      final Function<TransferZone, Set<TransferConnectoid>> connectoidsOfAccessZone,
      final Function<String, GtfsEntityIssue> discardIssueOf) {

    if(transferZoneUpstream==null || transferZoneDownstream == null){
      /* likely no mapping found for stops due to physical network not being close enough, i.e.,
       * routes/legs/nodes fall outside bounding box of physical network we are mapping to */
      var endpointCause = determineUnreachableEndpointCause(discardIssueOf);
      registerLegSegmentIssue(profiler, GtfsPlanitEntityIssue.LEG_SEGMENT_STOP_WITHOUT_TRANSFER_ZONE,
              endpointCause != null ? endpointCause.name() : ENDPOINT_STOP_RETAINED_SUBTYPE,
              /* the loss belongs to whatever befell the stop, so it says of the parser exactly what that did */
              endpointCause != null ? endpointCause.getDisposition() : null);
      return;
    }

    /* link service node to transfer zone access nodes (which are physical nodes) */
    var upstreamServiceNode = legSegment.getUpstreamServiceNode();
    var downstreamServiceNode = legSegment.getDownstreamServiceNode();
    var upstreamAccessNodes =
        findAccessNodesMatchingMapping(upstreamConnectoidsByAccessNode, upstreamServiceNode);
    var downstreamAccessNodes =
        findAccessNodesMatchingMapping(downstreamConnectoidsByAccessNode, downstreamServiceNode);
    if(upstreamAccessNodes.isEmpty() || downstreamAccessNodes.isEmpty()){
      /* distinguish a GTFS stop that was mapped to an incorrect physical access node upon an earlier path search from
       * an endpoint that has no access connectoid at all */
      boolean accessNodeMismatch =
              isAccessNodeMismatch(
                  connectoidsOfAccessZone, transferZoneUpstream, upstreamServiceNode, upstreamAccessNodes) ||
              isAccessNodeMismatch(
                  connectoidsOfAccessZone, transferZoneDownstream, downstreamServiceNode, downstreamAccessNodes);
      registerLegSegmentIssue(profiler,
              accessNodeMismatch
                      ? GtfsPlanitEntityIssue.LEG_SEGMENT_ENDPOINT_ACCESS_NODE_MISMATCH
                      : GtfsPlanitEntityIssue.LEG_SEGMENT_ENDPOINT_WITHOUT_ACCESS_CONNECTOID);
      return;
    }

    if (!layer.supports(mode)) {
      registerLegSegmentIssue(profiler, GtfsPlanitEntityIssue.LEG_SEGMENT_MODE_NOT_ON_LAYER);
      return;
    }

    /* both endpoints must retain a mode compatible connectoid, a single unreachable endpoint leaving no path to find */
    if (!hasConnectoidAllowingModeToStop(
            upstreamConnectoidsByAccessNode, upstreamAccessNodes, upstreamEntryZoneOf::get, mode) ||
        !hasConnectoidAllowingModeToStop(
            downstreamConnectoidsByAccessNode, downstreamAccessNodes, downstreamEntryZoneOf::get, mode)) {
      registerLegSegmentIssue(profiler, GtfsPlanitEntityIssue.LEG_SEGMENT_ENDPOINT_WITHOUT_ACCESS_CONNECTOID);
      return;
    }

    /* the paths of the access nodes left, in the order of the access nodes */
    final List<SimpleDirectedPath> allLegSegmentPathOptions = new ArrayList<>();
    for (var upstreamAccessNode : upstreamAccessNodes) {
      var pathsByDownstreamAccessNode = pathsByAccessNodes.getOrDefault(upstreamAccessNode, Map.of());
      for (var downstreamAccessNode : downstreamAccessNodes) {
        allLegSegmentPathOptions.addAll(pathsByDownstreamAccessNode.getOrDefault(downstreamAccessNode, List.of()));
      }
    }

    // when no options are found but connectoids support current mode, issue a warning
    if (allLegSegmentPathOptions.isEmpty()) {
      registerLegSegmentIssue(profiler, GtfsPlanitEntityIssue.LEG_SEGMENT_NO_ELIGIBLE_PHYSICAL_PATH);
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
    legSegment.setPhysicalParentSegments(IterableUtils.toTypeCastList(chosenPath));
  }
}
