package org.goplanit.gtfs.converter.zoning.handler;

import org.goplanit.gtfs.converter.GtfsConverterModeMappingData;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.entity.GtfsStop;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.utils.geo.GeoContainerUtils;
import org.goplanit.utils.id.ExternalIdAble;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.connectoid.ZoneConnectoidType;
import org.goplanit.zoning.Zoning;
import org.locationtech.jts.index.quadtree.Quadtree;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.logging.Logger;

/**
 * Zoning handler data specifically tailored towards transfer zones
 *
 * @author markr
 */
public class GtfsZoningHandlerTransferZoneData extends GtfsConverterModeMappingData {

  /**
   * Function to hide implementation of mapping between GTFS Stop id and transfer zone
   *
   * @author markr
   */
  public static class GtfsStopIdToTransferZone implements Function<String, TransferZone> {

    private final Map<String, TransferZone> mappedTransferZonesByGtfsStopId;

    /** Constructor
     * @param mappedTransferZonesByGtfsStopId containing the mapping two wrap*/
    private GtfsStopIdToTransferZone(Map<String, TransferZone> mappedTransferZonesByGtfsStopId){
      this.mappedTransferZonesByGtfsStopId = mappedTransferZonesByGtfsStopId;
    }

    /**
     * Collect the transfer zone a GTFS stop is mapped to
     *
     * @param gtfsStopId to collect the transfer zone for
     * @return transfer zone, null when the stop is mapped to none
     */
    @Override
    public TransferZone apply(String gtfsStopId) {
      return mappedTransferZonesByGtfsStopId.get(gtfsStopId);
    }
  }

  /** Logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsZoningHandlerTransferZoneData.class.getCanonicalName());

  /** Track all registered/mapped transfer zones by their GTFS stop id */
  private Map<String, TransferZone> mappedTransferZoneByGtfsStopId;

  /** track all supported pt service modes for (partly pre-existing) PLANit transfer zones, created or to be created,
   * and their directed connectoids, to pinpoint PT stop locations on the physical road network more accurately than
   * the location of the transfer zone (pole, platform), which might not match the GTFS stop locations */
  private Map<TransferZone,Set<TransferConnectoid>> transferZoneConnectoidIndex;

  /** track existing transfer zones present geo spatially to be able to fuse with GTFS data when appropriate */
  private Quadtree geoIndexPreExistingTransferZones;

  /** track existing transfer zones by their external id to be able to fuse with GTFS data when manually
   * overwritten by user */
  private Map<String, TransferZone> preExistingTransferZonesByExternalId;

  /** track all GTFS stops mapped to pre-existing transfer zones, so earlier matches can be corrected, for example when
   * a transfer zone based on OSM was incomplete and should be split in two: there are stops on both sides of the
   * road, but OSM only has a stop on one side. Then the earlier mapped GTFS stop must be retrievable to decide how to
   * proceed
   */
  private Map<String, GtfsStop> mappedGtfsStops;

  /** the transfer zones the reader created, for a GTFS stop no existing zone matched */
  private Set<TransferZone> createdTransferZones;

  /** initialise data tracking containers
   *
   * @param settings to use
   * @param zoning to use
   */
  private void initialise(GtfsZoningReaderSettings settings, Zoning zoning){
    this.mappedTransferZoneByGtfsStopId = new HashMap<>();
    this.transferZoneConnectoidIndex = new HashMap<>();
    this.mappedGtfsStops = new HashMap<>();
    this.createdTransferZones = new HashSet<>();

    // geo indexed existing transfer zones
    this.geoIndexPreExistingTransferZones = GeoContainerUtils.toGeoIndexed(zoning.getTransferZones());
    // external id indexed existing transfer zones (relying on single and unique external id per transfer zone!),
    // used for quickly finding overwritten mappings between GTFS stops and existing transfer zones
    this.preExistingTransferZonesByExternalId = zoning.getTransferZones().toMap(ExternalIdAble::getExternalId);

    /* index: MODE <-> (pre-existing) TRANSFER ZONE */
    // todo: we are not doing anything with modes in underlying registered mapping??? -> fix or simplify
    if(!zoning.getTransferConnectoids().isEmpty()){
      /* derive mode support for each transfer zone based on its connectoid (segments) modes. Used to improve
      matching of GTFS stops to existing stops in the provided network/zoning */
      var connectoidsByAccessZone = zoning.getTransferConnectoids().createIndexByAccessZone();
      for(var entry :connectoidsByAccessZone.entrySet()){
        if(entry.getKey() instanceof TransferZone){
          var transferZone = (TransferZone) entry.getKey();
          for(var dirConnectoid : entry.getValue()){
            for(var type : dirConnectoid.getAccessZoneEntriesByType(transferZone).keySet()){
              /* register on transfer zone */
              registerTransferZoneToConnectoidModes(
                  transferZone, type, dirConnectoid, dirConnectoid.getAllowedModesFrom(
                      transferZone, type, getActivatedPlanitModes()));
            }
          }
        }
      }
    }

  }

  /**
   * Constructor
   *
   * @param serviceNetwork to use
   * @param settings        to use
   * @param referenceZoning to use
   */
  public GtfsZoningHandlerTransferZoneData(
      ServiceNetwork serviceNetwork,
      GtfsZoningReaderSettings settings,
      Zoning referenceZoning){
    super(serviceNetwork, settings);
    initialise(settings, referenceZoning);
  }

  /**
   * Reset the PLANit data tracking containers
   */
  public void reset() {
    mappedTransferZoneByGtfsStopId.clear();
    transferZoneConnectoidIndex.clear();
    geoIndexPreExistingTransferZones = null;
    preExistingTransferZonesByExternalId.clear();
    createdTransferZones.clear();
  }

  /**
   * Register transfer zone as mapped to a GTFS stop, index it by its GtfsStopId, and register the stop as mapped.
   * <p>
   * A stop id indexes a single stop, so registering a second stop under an id already taken displaces the first, which
   * is returned to the caller to account for
   * </p>
   * <p>
   * A stop likewise indexes a single transfer zone, being boarded from one place however many the settings map it to,
   * so the last zone registered for it is the one its services call at
   * </p>
   *
   * @param gtfsStop to register on PLANit transfer zone
   * @param transferZone to register one
   * @return the stop displaced by this registration, null when the id was free or held this same stop
   */
  public GtfsStop registerMappedGtfsStop(GtfsStop gtfsStop, TransferZone transferZone) {
    mappedTransferZoneByGtfsStopId.put(gtfsStop.getStopId(), transferZone);

    var oldStop = mappedGtfsStops.put(gtfsStop.getStopId(), gtfsStop);
    return oldStop != null && !oldStop.equals(gtfsStop) ? oldStop : null;
  }

  /**
   * Get the transfer zone that the GTFS stop was already mapped to (if any)
   *
   * @param gtfsStop to use
   * @return PLANit transfer zone it is mapped to, null if no mapping exists yet
   */
  public TransferZone getMappedTransferZone(GtfsStop gtfsStop){
    return mappedTransferZoneByGtfsStopId.get(gtfsStop.getStopId());
  }

  /**
   * Collect, for each transfer zone carrying at least one mapped GTFS stop, how many stops it carries, a transfer
   * zone serving as many stops as the feed separately identifies for the place it represents
   *
   * @return number of mapped GTFS stops per transfer zone
   */
  public Collection<Long> getMappedGtfsStopsPerTransferZone() {
    return mappedTransferZoneByGtfsStopId.values().stream().collect(
        Collectors.groupingBy(Function.identity(), Collectors.counting())).values();
  }

  /**
   * Check if transfer zone already has a mapped GTFS stop
   *
   * @param transferZone to check
   * @return true when already mapped by GTFS stop, false otherwise
   */
  public boolean hasMappedGtfsStop(TransferZone transferZone) {
    return mappedTransferZoneByGtfsStopId.containsValue(transferZone);
  }

  /**
   * Retrieve a GTFS stop that has been mapped to a pre-existing PLANit transfer zone
   *
   * @param gtfsStopId to use
   * @return found GTFS stop (if any)
   */
  public GtfsStop getMappedGtfsStop(String gtfsStopId) {
    return mappedGtfsStops.get(gtfsStopId);
  }

  /**
   * The pt services modes supported on the given transfer zone,with entries of type PT_VEHICLE_STOP
   *
   * @param planitTransferZone to get supported pt service modes for
   * @param modesFilter to select from
   * @return found PLANit modes, empty when the zone has no connectoid for an activated mode
   */
  public Set<Mode> getSupportedPtModesIn(
      TransferZone planitTransferZone, Set<Mode> modesFilter){
    var ptConnectoids = getTransferZoneConnectoids(planitTransferZone);
    Set<Mode> ptServiceModes = new HashSet<>();
    for(var connectoid : ptConnectoids) {
      ptServiceModes.addAll(connectoid.getAllowedModesFrom(
          planitTransferZone, ZoneConnectoidType.PT_VEHICLE_STOP, modesFilter));
    }
    return ptServiceModes;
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
      Collection<Mode> activatedPlanitModes) {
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

    if(!directedConnectoid.isModeAllowed(transferZone, type, activatedPlanitMode, false)){
      return;
    }

    /* at least one activated PT service mode present on connectoid, register it */
    // todo: should become type and mode aware
    transferZoneConnectoidIndex.putIfAbsent(transferZone, new HashSet<>());
    transferZoneConnectoidIndex.get(transferZone).add(directedConnectoid);
  }

  /**
   * Connectoids related to Pt activated modes available for this transfer zone
   * @param transferZone to extract for
   * @return known connectoids, empty when the zone has no connectoid for an activated mode
   */
  public Set<TransferConnectoid> getTransferZoneConnectoids(TransferZone transferZone) {
    return transferZoneConnectoidIndex.getOrDefault(transferZone, Set.of());
  }

  /**
   * Verify if a transfer zone has a connectoid for an activated mode. A pre-existing zone may have none, for example
   * when its only connectoid serves pedestrians
   *
   * @param transferZone to verify
   * @return true when it has such a connectoid, false otherwise
   */
  public boolean hasConnectoidForActivatedMode(TransferZone transferZone) {
    return !getTransferZoneConnectoids(transferZone).isEmpty();
  }

  /**
   * Get all the geo indexed transfer zones as a quad tree
   *
   * @return registered geo indexed transfer zones
   */
  public Quadtree getGeoIndexedPreExistingTransferZones() {
    return this.geoIndexPreExistingTransferZones;
  }

  /**
   * Get all the existing transfer zones by their external id
   *
   * @return existing transfer zones by external id
   */
  public Map<String, TransferZone> getPreExistingTransferZonesByExternalId() {
    return preExistingTransferZonesByExternalId;
  }

  /**
   * Create mapping function while hiding how the mapping is stored
   *
   * @return function that can map GTFS stop ids to transfer zones based on internal state of this data tracker
   */
  public Function<String, TransferZone> createGtfsStopToTransferZonesMappingFunction() {
    return new GtfsStopIdToTransferZone(this.mappedTransferZoneByGtfsStopId);
  }

  /**
   * Register a transfer zone the reader created, for a GTFS stop no existing zone matched
   *
   * @param transferZone created
   */
  public void registerCreatedTransferZone(TransferZone transferZone) {
    createdTransferZones.add(transferZone);
  }

  /**
   * Whether the reader created this transfer zone, for a GTFS stop no existing zone matched
   *
   * @param transferZone to check
   * @return true for a zone the reader created
   */
  public boolean isCreatedTransferZone(TransferZone transferZone) {
    return createdTransferZones.contains(transferZone);
  }

}
