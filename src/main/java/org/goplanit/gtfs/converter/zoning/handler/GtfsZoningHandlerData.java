package org.goplanit.gtfs.converter.zoning.handler;

import org.geotools.geometry.jts.JTS;
import org.goplanit.converter.utils.ProjectedBoundingAreaHelper;
import org.goplanit.converter.zoning.ZoningConverterCommonData;
import org.goplanit.gtfs.converter.GtfsConverterModeMappingData;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityDiagnostics;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityScope;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.entity.GtfsStop;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.geo.PlanitJtsCrsUtils;
import org.goplanit.utils.geo.PlanitJtsUtils;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeDimension;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeState;
import org.goplanit.gtfs.enums.GtfsObjectType;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.utils.service.routed.RoutedService;
import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityIssue;
import org.goplanit.gtfs.util.GtfsConverterReaderHelper;
import org.goplanit.utils.misc.LogCollator;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.connectoid.ZoneConnectoidType;
import org.goplanit.zoning.Zoning;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.quadtree.Quadtree;
import org.geotools.api.referencing.operation.MathTransform;

import java.util.*;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Track data used during handling/parsing of GTFS Stops which end up being converted into PLANit transfer zones
 *
 * @author markr
 */
public class GtfsZoningHandlerData extends GtfsConverterModeMappingData {

  /** Logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsZoningHandlerData.class.getCanonicalName());

  // EXOGENOUS DATA TRACKING/SETTINGS

  /** routed service to utilise */
  private final RoutedServices routedServices;

  /** profiler stats to update across applying of various zoning handlers that use this data instance */
  private final GtfsZoningHandlerProfiler handlerProfiler;

  /** All pre-existing service nodes, by their GTFS stop id, with the modes each supports through the routed services
   * visiting it. A service node may reside in a layer supporting many modes while itself only covering a few routed
   * services with a subset of modes, so these are identified separately, for better matching results when mapping
   * service nodes/stops to GTFS stops here*/
  private Map<String, Pair<ServiceNode, List<Mode>>> serviceNodeModesByGtfsStopId;

  // LOCAL DATA TRACKING - UPDATED WHILE PROCESSING

  /** track spatially indexed links and connectoids by location and other common data using the PLANit core
   * functionality out of the box */
  private ZoningConverterCommonData commonConverterData;

  /** track transfer zone data */
  private GtfsZoningHandlerTransferZoneData transferZoneData;

  // STATIC INFORMATION DURING PROCESSING

  /** bounding area helper to use either based on configured bounding area, or inferred from PLANit network */
  private ProjectedBoundingAreaHelper boundingAreaHelper;

  /** geo tools with CRS based configuration to apply */
  private PlanitJtsCrsUtils geoToolsInPlanitCrs;

  /** apply this transformation to all coordinates so they are consistent with the underlying PLANit entities */
  private MathTransform crsTransformGtfsToPlanit;

  // TO POPULATE

  /** Zoning to populate (further) */
  private final Zoning zoning;

  /**
   * Initialise the tracking of data
   *
   * @param settings to use
   */
  protected void initialise(GtfsZoningReaderSettings settings){
    this.serviceNodeModesByGtfsStopId = new HashMap<>();

    var connectoidData = new GtfsZoningHandlerConnectoidData(getServiceNetwork(), getZoning());
    this.commonConverterData = new ZoningConverterCommonData(
        getServiceNetwork().getParentNetwork(), getZoning(), connectoidData);
    /* all links across all used layers for activated modes in geoindexed format */
    commonConverterData.recreateSpatiallyIndexedLinks();

    // geotools in network CRS
    this.geoToolsInPlanitCrs =
        new PlanitJtsCrsUtils(getServiceNetwork().getParentNetwork().getCoordinateReferenceSystem());
    // transform from GTFS native WGS84 to network CRS
    this.crsTransformGtfsToPlanit = PlanitJtsUtils.findMathTransform(
        PlanitJtsCrsUtils.DEFAULT_GEOGRAPHIC_CRS, geoToolsInPlanitCrs.getCoordinateReferenceSystem());

    /* index: MODE -> (pre-existing) SERVICE NODE */
    var emptyRoutedServices = new ArrayList<RoutedService>();
    getRoutedServices().getLayers().streamServices().forEach(routedService -> {
      if(!routedService.getTripInfo().hasAnyTrips()){
        emptyRoutedServices.add(routedService);
        return;
      }

      var usedServiceNodes = routedService.getTripInfo().getScheduleBasedTrips().determineUsedServiceNodes();
      usedServiceNodes.addAll(routedService.getTripInfo().getFrequencyBasedTrips().determineUsedServiceNodes());
      /* mode specific service nodes */
      for(var serviceNode :  usedServiceNodes) {
        var gtfsStopId = getSettings().getServiceNodeToGtfsStopIdFunction().apply(serviceNode);
        var entry = this.serviceNodeModesByGtfsStopId.get(gtfsStopId);
        if(entry == null) {
          entry = Pair.of(serviceNode, new ArrayList<>(1));
          this.serviceNodeModesByGtfsStopId.put(gtfsStopId, entry);
        }
        var supportedModes = entry.second();
        if(!supportedModes.contains(routedService.getMode())){
          supportedModes.add(routedService.getMode());
        }
      }
    });
    emptyRoutedServices.forEach(routedService -> getProfiler().getPlanitEntityDiagnostics().registerIssue(
        GtfsPlanitEntityIssue.ROUTED_SERVICE_WITHOUT_TRIPS_AT_ZONING,
        String.valueOf(routedService.getId()), routedService.getIdsAsString()));

    this.boundingAreaHelper = GtfsConverterReaderHelper.createBoundingAreaHelper(
        settings, getServiceNetwork().getParentNetwork());
  }

  /**
   * Constructor
   *
   * @param settings to use
   * @param zoningToPopulate the zoning to populate
   * @param serviceNetwork to use
   * @param routedServices to use
   * @param handlerProfiler to use
   */
  public GtfsZoningHandlerData(
      final GtfsZoningReaderSettings settings,
      final Zoning zoningToPopulate,
      final ServiceNetwork serviceNetwork,
      final RoutedServices routedServices,
      final GtfsZoningHandlerProfiler handlerProfiler){
    super(serviceNetwork, settings);
    this.zoning = zoningToPopulate;
    this.routedServices = routedServices;
    this.handlerProfiler = handlerProfiler;

    initialise(settings);
    this.transferZoneData = new GtfsZoningHandlerTransferZoneData(serviceNetwork, settings, zoningToPopulate);
  }

  /**
   * Collect the mapped PLANit pt mode using this GTFS stop
   *
   * @param gtfsStop to collect PLANit mode for
   * @return found PLANit modes, or null if none is found
   */
  public List<Mode> getSupportedPtModes(GtfsStop gtfsStop){
    var resultPair = this.serviceNodeModesByGtfsStopId.get(gtfsStop.getStopId());
    return resultPair!=null ? resultPair.second() : null;
  }

  /**
   * Access to the zoning to populate
   * @return zoning to populate (further)
   */
  public Zoning getZoning() {
    return zoning;
  }

  /** Access to the routed services container
   * @return the routed services  being populated
   */
  public RoutedServices getRoutedServices(){
    return this.routedServices;
  }

  /**
   * Collect the diagnostics recording what became of each GTFS entity
   *
   * @return diagnostics
   */
  public GtfsEntityDiagnostics getDiagnostics() {
    return handlerProfiler.getDiagnostics();
  }

  /**
   * Access to profiler
   *
   * @return profiler
   */
  public GtfsZoningHandlerProfiler getProfiler() {
    return handlerProfiler;
  }

  /**
   * Access to GTFS zoning reader settings
   *
   * @return user configuration settings
   */
  @Override
  public GtfsZoningReaderSettings getSettings() {
    return (GtfsZoningReaderSettings) super.getSettings();
  }

  /**
   * Get geo tools to provide PLANit related GIS functionality
   *
   * @return geo tools
   */
  public PlanitJtsCrsUtils getGeoToolsInPlanitCrs(){
    return this.geoToolsInPlanitCrs;
  }

  /**
   * Get Math transform to apply on the fly transformations for the CRS at hand
   *
   * @return transformation
   */
  public MathTransform getCrsTransformGtfsToPlanit() {
    return this.crsTransformGtfsToPlanit;
  }

  /**
   * Access to common converter tracking data
   *
   * @return instance
   */
  public ZoningConverterCommonData getConverterData(){
    return commonConverterData;
  }

  // TRANSFER ZONE METHODS

  /**
   * Register transfer as mapped to a GTFS stop, index it by its GtfsStopId, and register the stops mode as supported
   * on the PLANit transfer zone (if not already present)
   *
   * @param gtfsStop to register on PLANit transfer zone
   * @param transferZone to register one
   */
  public void registerMappedGtfsStop(GtfsStop gtfsStop, TransferZone transferZone) {
    var displacedStop = transferZoneData.registerMappedGtfsStop(gtfsStop, transferZone);
    if(displacedStop != null){
      getDiagnostics().registerIssue(
          GtfsEntityIssue.STOP_DUPLICATE_ID, displacedStop.getLocationType(), displacedStop.getStopId(),
          displacedStop);
    }
  }

  /**
   * Get the transfer zone that the GTFS stop was already mapped to (if any)
   *
   * @param gtfsStop to use
   * @return PLANit transfer zone it is mapped to, null if no mapping exists yet
   */
  public TransferZone getMappedTransferZone(GtfsStop gtfsStop){
    return transferZoneData.getMappedTransferZone(gtfsStop);
  }

  /**
   * Collect, for each transfer zone carrying at least one mapped GTFS stop, how many stops it carries
   *
   * @return number of mapped GTFS stops per transfer zone
   */
  public Collection<Long> getMappedGtfsStopsPerTransferZone() {
    return transferZoneData.getMappedGtfsStopsPerTransferZone();
  }

  /**
   * Check if transfer zone already has a mapped GTFS stop
   * @param transferZone to check
   * @return true when already mapped by GTFS stop, false otherwise
   */
  public boolean hasMappedGtfsStop(TransferZone transferZone) {
    return transferZoneData.hasMappedGtfsStop(transferZone);
  }

  /**
   * Retrieve a GTFS stop that has been mapped to a pre-existing PLANit transfer zone
   *
   * @param gtfsStopId to use
   * @return found GTFS stop (if any)
   */
  public GtfsStop getMappedGtfsStop(String gtfsStopId) {
    return transferZoneData.getMappedGtfsStop(gtfsStopId);
  }

  /**
   * The pt services modes supported on the given transfer zone with entries of type PT_VEHICLE_STOP
   *
   * @param planitTransferZone to get supported pt service modes for
   * @param modesFilter to select from
   * @return found PLANit modes
   */
  public Set<Mode> getSupportedPtModesIn(
      TransferZone planitTransferZone, Set<Mode> modesFilter){
    return transferZoneData.getSupportedPtModesIn(planitTransferZone, modesFilter);
  }

  /**
   * Update registered and activated pt modes and their access information on transfer zone
   *
   * @param transferZone        to update for
   * @param type the type restriction
   * @param directedConnectoid  to extract access information from
   * @param activatedPlanitModes supported modes
   */
  public void registerTransferZoneToConnectoidModes(
      TransferZone transferZone,
      ZoneConnectoidType type,
      TransferConnectoid directedConnectoid,
      Set<Mode> activatedPlanitModes) {
    activatedPlanitModes.forEach(
        m -> registerTransferZoneToConnectoidMode(transferZone, type, directedConnectoid, m));
  }
  /**
   * Update registered and activated mode and their access information on transfer zone
   *
   * @param transferZone        to update for
   * @param type the type restriction
   * @param directedConnectoid  to extract access information from
   * @param activatedPlanitMode supported modes
   */
  public void registerTransferZoneToConnectoidMode(
      TransferZone transferZone,
      ZoneConnectoidType type,
      TransferConnectoid directedConnectoid,
      Mode activatedPlanitMode) {
    transferZoneData.registerTransferZoneToConnectoidMode(transferZone, type, directedConnectoid, activatedPlanitMode);
  }

  /**
   * Connectoids related to Pt activated modes available for this transfer zone
   * @param transferZone to extract for
   * @return known connectoids, empty when the zone has no connectoid for an activated mode
   */
  public Set<TransferConnectoid> getTransferZoneConnectoids(TransferZone transferZone) {
    return transferZoneData.getTransferZoneConnectoids(transferZone);
  }

  /**
   * Verify if a transfer zone has a connectoid for an activated mode, see
   * {@link GtfsZoningHandlerTransferZoneData#hasConnectoidForActivatedMode(TransferZone)}
   *
   * @param transferZone to verify
   * @return true when it has such a connectoid, false otherwise
   */
  public boolean hasConnectoidForActivatedMode(TransferZone transferZone) {
    return transferZoneData.hasConnectoidForActivatedMode(transferZone);
  }


  /**
   * Get all the geo indexed transfer zones as a quad tree
   *
   * @return registered geo indexed transfer zones
   */
  public Quadtree getGeoIndexedPreExistingTransferZones() {
    return transferZoneData.getGeoIndexedPreExistingTransferZones();
  }

  /**
   * Get all the existing transfer zones by their external id
   *
   * @return existing transfer zones by external id
   */
  public Map<String, TransferZone> getPreExistingTransferZonesByExternalId() {
    return transferZoneData.getPreExistingTransferZonesByExternalId();
  }

  /**
   * Create mapping function while hiding how the mapping is stored
   *
   * @return function that can map GTFS stop ids to transfer zones based on internal state of this data tracker
   */
  public Function<String, TransferZone> createGtfsStopToTransferZoneMappingFunction() {
    return transferZoneData.createGtfsStopToTransferZonesMappingFunction();
  }

  /**
   * Register a transfer zone the reader created, for a GTFS stop no existing zone matched
   *
   * @param transferZone created
   */
  public void registerCreatedTransferZone(TransferZone transferZone) {
    transferZoneData.registerCreatedTransferZone(transferZone);
  }

  /**
   * Whether the reader created this transfer zone, for a GTFS stop no existing zone matched
   *
   * @param transferZone to check
   * @return true for a zone the reader created
   */
  public boolean isCreatedTransferZone(TransferZone transferZone) {
    return transferZoneData.isCreatedTransferZone(transferZone);
  }

  /**
   * Access to bounding area helper
   *
   * @return bounding area helper
   */
  public ProjectedBoundingAreaHelper getBoundingAreaHelper() {
    return this.boundingAreaHelper;
  }
}
