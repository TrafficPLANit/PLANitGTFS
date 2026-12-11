package org.goplanit.gtfs.parallel;

import org.goplanit.algorithms.shortest.ShortestPathAStar;
import org.goplanit.cost.CostUtils;
import org.goplanit.cost.physical.AbstractPhysicalCost;
import org.goplanit.gtfs.converter.GtfsConverterModeMappingData;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.intermodal.GtfsIntegrationProfiler;
import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.network.transport.TransportModelNetworkUtils;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.geo.GeoContainerUtils;
import org.goplanit.utils.geo.PlanitJtsCrsUtils;
import org.goplanit.utils.geo.PlanitJtsUtils;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.service.ServiceLeg;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.Zone;
import org.goplanit.zoning.Zoning;
import org.geotools.api.referencing.operation.MathTransform;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.index.quadtree.Quadtree;

import java.util.*;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Data for integration where we create some local mappings based on the mode mapping from the settings among
 * other things.
 */
public class AStarBatchExecutionData {

  /** logger to use */
  private static final Logger LOGGER = Logger.getLogger(AStarBatchExecutionData.class.getCanonicalName());

  private final ServiceNetwork serviceNetwork;

  /** the routed services whose trips run over the service network's leg segments */
  private final RoutedServices routedServices;

  private final GtfsConverterModeMappingData modeMappingData;

  /** profiler tracking what became of each service leg segment and the GTFS entities behind it */
  private final GtfsIntegrationProfiler profiler;

  // local data during execution
  private Map<Zone, Set<TransferConnectoid>> connectoidsByAccessZone;

  private final Map<Mode, double[]> linkSegmentCostsByMode;

  private final Map<Mode, Double> heuristicMultiplierByMode;

  private final DirectedVertex[] idIndexedVerticesAllLayers;

  private final Function<ServiceNode, String> serviceNodeToGtfsStopIdMapping;

  private final Function<String, TransferZone> gtfsStopIdToTransferZoneMapping;

  /** the location of each GTFS stop in WGS84, null where unknown */
  private final Function<String, Point> gtfsStopIdToLocationMapping;

  /** the radius around a GTFS stop within which the zoning reader looks for transfer zones to match it to */
  private final double gtfsStopToTransferZoneSearchRadiusMeters;

  /** the transfer zones, spatially indexed, in the network's coordinate reference system */
  private final Quadtree geoIndexedTransferZones;

  /** geo tools of the network's coordinate reference system */
  private final PlanitJtsCrsUtils geoTools;

  /** the transform of a GTFS location, in WGS84, to the network's coordinate reference system */
  private final MathTransform crsTransformGtfsToPlanit;

  /**
   * what a GTFS stop was discarded for during the preceding stages, null where it survived them or was never seen.
   * <p>
   * An unreachable endpoint of a leg segment is only worth reporting as a fault of this integration when the stop
   * behind it was one the run meant to keep. Where the stop was already let go for a reason of its own, that reason
   * explains it, and this lookup supplies it
   * </p>
   */
  private final Function<String, GtfsEntityIssue> gtfsStopIdToDiscardIssueMapping;

  /** the distance each leg segment covers between its stops in meters, as the feed gives it, null where none */
  private final Function<ServiceLegSegment, Double> legSegmentToShapeDistTraveledMetersMapping;

  /** shortest path algorithm used specific to each mode (and its link segment costs). We make it thread local so
   * it can be used in multi-threaded setup as it is not thread safe to use across threads */
  private ThreadLocal<Map<Mode, ShortestPathAStar>> shortestPathAlgoByModePerThread =
          ThreadLocal.withInitial(HashMap::new);

  /** track the expected mode to be used for a given service leg (before physical link segments have been
   * attached), based on the routed services that traverse it (which do have a mode) */
  private final Map<ServiceLeg, Mode> serviceLegToModeMapping;

  /**
   * Create and initialise shortest path algorithm with free flow costs for the
   * entire network for a given mode, so it can be reused when needed. NOT THREAD SAFE, NEEDS TO BE CREATED
   * WITHIN A THREAD LOCAL TO BE SAFE
   *
   * @param mode algo for this mode
   */
  private ShortestPathAStar createNewShortestPathAlgo(Mode mode) {
    /* prep shortest path algorithm (costs) per mode across network link segments for path searching, since costs
     * are fixed, we can do this beforehand and reuse */
    return new ShortestPathAStar(
            linkSegmentCostsByMode.get(mode),
            idIndexedVerticesAllLayers,
            serviceNetwork.getParentNetwork().getCoordinateReferenceSystem(),
            heuristicMultiplierByMode.get(mode));
  }

  /**
   * Constructor
   *
   * @param serviceNetwork       to use
   * @param routedServices       to use
   * @param zoning               to use
   * @param modeMappingData functionality and utils on mode mapping between GTFS and PLANit modes
   * @param serviceNodeToGtfsStopIdMapping mapping to use
   * @param gtfsStopIdToTransferZoneMapping mapping to use
   * @param gtfsStopIdToLocationMapping the location of each GTFS stop in WGS84, null where unknown
   * @param gtfsStopToTransferZoneSearchRadiusMeters the radius around a GTFS stop within which the zoning reader
   *                                                 looks for transfer zones to match it to
   * @param gtfsStopIdToDiscardIssueMapping what a GTFS stop was discarded for by the preceding stages, if anything
   * @param legSegmentToShapeDistTraveledMetersMapping the distance a leg segment covers between its stops in meters,
   *                                                   as the feed gives it, null where it gives none
   * @param profiler             to track integration statistics and diagnostics into
   * @param physicalCost         to use for cost provision
   * @param eligibleServiceModes to use for creation of link segment costs per mode
   */
  public AStarBatchExecutionData(
          ServiceNetwork serviceNetwork,
          RoutedServices routedServices,
          Zoning zoning,
          GtfsConverterModeMappingData modeMappingData,
          Function<ServiceNode, String> serviceNodeToGtfsStopIdMapping,
          Function<String, TransferZone> gtfsStopIdToTransferZoneMapping,
          Function<String, Point> gtfsStopIdToLocationMapping,
          double gtfsStopToTransferZoneSearchRadiusMeters,
          Function<String, GtfsEntityIssue> gtfsStopIdToDiscardIssueMapping,
          Function<ServiceLegSegment, Double> legSegmentToShapeDistTraveledMetersMapping,
          GtfsIntegrationProfiler profiler,
          AbstractPhysicalCost physicalCost,
          Collection<Mode> eligibleServiceModes){

    this.serviceNetwork = serviceNetwork;
    this.routedServices = routedServices;
    this.modeMappingData = modeMappingData;
    this.serviceNodeToGtfsStopIdMapping = serviceNodeToGtfsStopIdMapping;
    this.gtfsStopIdToTransferZoneMapping = gtfsStopIdToTransferZoneMapping;
    this.gtfsStopIdToLocationMapping = gtfsStopIdToLocationMapping;
    this.gtfsStopToTransferZoneSearchRadiusMeters = gtfsStopToTransferZoneSearchRadiusMeters;
    this.geoIndexedTransferZones = GeoContainerUtils.toGeoIndexed(zoning.getTransferZones());
    this.geoTools = new PlanitJtsCrsUtils(serviceNetwork.getParentNetwork().getCoordinateReferenceSystem());
    this.crsTransformGtfsToPlanit = PlanitJtsUtils.findMathTransform(
        PlanitJtsCrsUtils.DEFAULT_GEOGRAPHIC_CRS, geoTools.getCoordinateReferenceSystem());
    this.gtfsStopIdToDiscardIssueMapping = gtfsStopIdToDiscardIssueMapping;
    this.legSegmentToShapeDistTraveledMetersMapping = legSegmentToShapeDistTraveledMetersMapping;
    this.profiler = profiler;


    // initialise and cach shared reusable data
    {
      var physicalNetwork = serviceNetwork.getParentNetwork();

      // constant and fixed across all threads, so cache once and reuse
      this.idIndexedVerticesAllLayers =
              TransportModelNetworkUtils.createIdIndexedVerticesAllLayers(physicalNetwork, zoning.getVirtualNetwork());

      // constant and fixed across all threads, so cache once and reuse
      this.linkSegmentCostsByMode = new HashMap<>();
      this.heuristicMultiplierByMode = new HashMap<>();
      for(var mode : eligibleServiceModes) {
        /* populate based on cost configuration and underlying physical network's link segments and connectoids */
        double[] modalLinkSegmentCosts = CostUtils.createAndPopulateModalSegmentCost(
                mode, physicalCost, physicalNetwork);
        linkSegmentCostsByMode.put(mode, modalLinkSegmentCosts);

        double heuristicMultiplier = Math.min(
                1.0 / mode.getMaximumSpeedKmH(), physicalNetwork.getLayerByMode(mode).findMaximumPaceHKm(mode));
        heuristicMultiplierByMode.put(mode, heuristicMultiplier);
      }

      this.connectoidsByAccessZone = zoning.getTransferConnectoids().createIndexByAccessZone();

      /* infer the modes for each service leg based on the routed services that use it, this reduced the complexity of
       * finding paths  for a leg and allows for validity check, in case routes with different PLANit modes use the same
       * leg (which we do not allow) essentially, each mode potentially obtains its own service network in terms of legs
       * and leg segments when they would use different physical routes between service nodes */
      this.serviceLegToModeMapping = new HashMap<>();
      routedServices.getLayers().forEach(l -> l.forEach(rs -> rs.forEach(
              s -> s.getTripInfo().streamLegSegments().forEach(
                      ls -> serviceLegToModeMapping.put(ls.getParent(), s.getMode())))));
    }
  }

  /**
   * The transfer zones near a GTFS stop, found as the zoning reader finds the zones it may match the stop to: those
   * within or touching the square of the GTFS stop to transfer zone search radius around the stop's location
   *
   * @param gtfsStopId of the stop
   * @return the transfer zones near it, none when its location is not known
   */
  public Collection<TransferZone> findTransferZonesNearGtfsStop(String gtfsStopId) {
    var location = gtfsStopIdToLocationMapping.apply(gtfsStopId);
    if (location == null) {
      return List.of();
    }
    var projectedLocation = (Point) PlanitJtsUtils.transformGeometry(location, crsTransformGtfsToPlanit);
    return GeoContainerUtils.queryZoneQuadtree(
        geoIndexedTransferZones, projectedLocation, gtfsStopToTransferZoneSearchRadiusMeters, geoTools);
  }

  /**
   * Collect the routed services whose leg segments are searched
   *
   * @return routed services
   */
  public RoutedServices getRoutedServices() {
    return routedServices;
  }

  /**
   * Collect the service network the leg segments belong to
   *
   * @return service network
   */
  public ServiceNetwork getServiceNetwork() {
    return serviceNetwork;
  }

  /**
   * Collect the mapping from a service node to the GTFS stop id it stands for
   *
   * @return mapping
   */
  public Function<ServiceNode, String> getServiceNodeToGtfsStopIdMapping(){
    return serviceNodeToGtfsStopIdMapping;
  }

  /**
   * Collect the mapping from a GTFS stop id to the transfer zone it is mapped to
   *
   * @return mapping
   */
  public  Function<String, TransferZone> getGtfsStopIdToTransferZoneMapping(){
    return gtfsStopIdToTransferZoneMapping;
  }

  /**
   * Collect what a GTFS stop was discarded for by the stages preceding this integration
   *
   * @return mapping from GTFS stop id to the issue it was discarded for, yielding null where it was not
   */
  public Function<String, GtfsEntityIssue> getGtfsStopIdToDiscardIssueMapping(){
    return gtfsStopIdToDiscardIssueMapping;
  }

  /**
   * Collect the profiler to track integration statistics and diagnostics into
   *
   * @return profiler
   */
  public GtfsIntegrationProfiler getProfiler(){
    return profiler;
  }

  /**
   * Determine the expected mode to be used for a given service leg
   *
   * @param serviceLeg to find mode for based on routed services that use it
   * @return mode, null if entry does not exist
   */
  public Mode getExpectedModeForServiceLeg(ServiceLeg serviceLeg){
    return serviceLegToModeMapping.get(serviceLeg);
  }

  /**
   * The distance the feed gives between the two stops of a leg segment
   *
   * @param legSegment to find the distance for
   * @return distance in meters, null where the feed gives none
   */
  public Double getShapeDistTraveledMeters(ServiceLegSegment legSegment){
    return legSegmentToShapeDistTraveledMetersMapping.apply(legSegment);
  }


  /**
   * Collect PLANit mode if it is known as being activated, otherwise return null
   *
   * @param gtfsMode to check for
   * @return PLANit mode
   */
  public Mode getPrimaryPlanitModeIfActivated(RouteType gtfsMode){
    return modeMappingData.getPrimaryPlanitModeIfActivated(gtfsMode);
  }

  /**
   * Collect PLANit modes if it is known as being activated and compatible, otherwise return null
   *
   * @param gtfsMode to check for
   * @return all compatible PLANit modes in order from primary compatible to alternatives that one might consider,
   * null if not present
   */
  public List<Mode> getCompatiblePlanitModesIfActivated(RouteType gtfsMode){
    return modeMappingData.getCompatiblePlanitModesIfActivated(gtfsMode);
  }

  /**
   * Collect compatible PLANit modes from a given PLANit mode (if any). These only exist if a GTFS mode listed more
   * than one mapped PLANit mode, e.g. lightrail and tram, in which case lightrail would return tram and vice versa.
   *
   * @param planitMode to check for
   * @return all compatible PLANit modes
   */
  public Set<Mode> getCompatiblePlanitModesIfActivated(Mode planitMode){
    return modeMappingData.getCompatiblePlanitModesIfActivated(planitMode);
  }

  /**
   * Expand the mode to all compatible modes (if any) including the mode itself
   *
   * @param planitMode to expand
   * @return original mode supplemented with any compatible modes
   */
  public Set<Mode> expandWithCompatibleModes(Mode planitMode){
    return modeMappingData.expandWithCompatibleModes(planitMode);
  }

  /**
   * Collect the transfer connectoids giving access to a transfer zone
   *
   * @param transferZone to collect the connectoids for
   * @return connectoids, null when none gives access to it
   */
  public Set<TransferConnectoid> getConnectoidsByAccessZone(TransferZone transferZone) {
    return connectoidsByAccessZone.get(transferZone);
  }


  /**
   * Collect shortest path algorithm in a thread isolated way
   *
   * @param mode to get algo for
   * @return A* shortest path algo for current thread
   */
  public ShortestPathAStar getShortestPathAlgoForCurrentThread(Mode mode) {
    var mapForThread = shortestPathAlgoByModePerThread.get();
    return mapForThread.computeIfAbsent(mode,
            this::createNewShortestPathAlgo);
  }

}
