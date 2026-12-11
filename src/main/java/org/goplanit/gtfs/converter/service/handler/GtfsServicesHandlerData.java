package org.goplanit.gtfs.converter.service.handler;

import org.goplanit.gtfs.converter.GtfsConverterModeMappingData;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityDiagnostics;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.service.GtfsServicesHandlerProfiler;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.entity.GtfsCalendar;
import org.goplanit.gtfs.entity.GtfsTrip;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.utils.misc.CustomIndexTracker;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.service.ServiceLeg;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.service.routed.RoutedService;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.service.routed.RoutedServicesLayer;
import org.goplanit.utils.service.routed.RoutedTripSchedule;
import org.goplanit.utils.time.ExtendedLocalTime;

import java.time.LocalTime;
import org.goplanit.gtfs.util.GtfsConverterReaderHelper;
import org.goplanit.converter.utils.ProjectedBoundingAreaHelper;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Track data used during handling/parsing of GTFS routes
 */
public class GtfsServicesHandlerData extends GtfsConverterModeMappingData {

  private static final Logger LOGGER = Logger.getLogger(GtfsServicesHandlerData.class.getCanonicalName());

  // EXOGENOUS DATA TRACKING/SETTINGS

  /** profiler stats to update across applying of various handlers that use this data instance */
  private final GtfsServicesHandlerProfiler handlerProfiler;

  // LOCAL DATA TRACKING

  /** track activated service id calendars, containing at least a single activated day its trips are to be collected
   * for */
  private Map<String, GtfsCalendar> activeGtfsServiceIdCalendars;

  /** track all data mappings using a single 1:1 mapping*/
  private CustomIndexTracker customIndexTracker;


  /** index routed services by mode */
  private Map<Mode, RoutedServicesLayer> routedServiceLayerByMode;

  /** the mode each leg is attributed to. Knowing it ahead of the mapping to physical link segments avoids having to
   * split legs between adjacent stops serving several modes (each needing a different physical mapping)
   */
  private Map<ServiceLeg, Mode> serviceLegMapMapping;

  /**
   * the distance each leg segment covers between its two stops, in the unit of the feed's {@code shape_dist_traveled},
   * from the first trip giving it. Kept so the search for the leg segment's path can tell a vehicle driving round a
   * block from one turning at a stop
   */
  private final Map<ServiceLegSegment, Double> shapeDistTraveledByLegSegment = new HashMap<>();

  /**
   * GTFS ids of the stops within the area the run covers, established by the stop scope pre-pass.
   * <p>
   * Transient, unlike the rest of the state tracked here. It exists only so stop times can settle the scope of their
   * trip, and is released as soon as stop times have been read. Only the stops within the area are held, as they are by
   * far the fewer
   * </p>
   */
  private Set<String> gtfsStopIdsWithinArea;

  /** the area the run covers, against which the scope of a GTFS stop is established */
  private ProjectedBoundingAreaHelper boundingAreaHelper;

  /** GTFS ids of the routes whose trips are logged as they are read, by the routes the settings name to log */
  private final Set<String> gtfsRouteIdsLogged = new HashSet<>();

  // TO POPULATE

  /** routed service to populate (indirectly via mode indexed {@link #routedServiceLayerByMode}) */
  private final RoutedServices routedServices;


  /**
   * Initialise the tracking of data by indexing the layers by mode as well as creating PLANit entity based custom
   * indices that match the GTFS indices for quick lookups
   *
   * @param routedServices to use
   */
  private void initialise(final RoutedServices routedServices){

    /* lay indices by mode -> routedServicesLayer */
    routedServiceLayerByMode = routedServices.getLayers().indexLayersByMode();

    serviceLegMapMapping = new HashMap<>();
    gtfsStopIdsWithinArea = new HashSet<>();
    activeGtfsServiceIdCalendars = new HashMap<>();

    boundingAreaHelper = GtfsConverterReaderHelper.createBoundingAreaHelper(
        getSettings(), getServiceNetwork().getParentNetwork());

    customIndexTracker = new CustomIndexTracker();
    /* track routed service entries by external id (GTFS ROUTE_ID) */
    customIndexTracker.initialiseEntityContainer(RoutedService.class, (routedService) -> routedService.getExternalId());
    /* track GTFS trip entries by trip id (GTFS TRIP_ID) */
    customIndexTracker.initialiseEntityContainer(GtfsTrip.class, (gtfsTrip) -> gtfsTrip.getTripId());
    /* track PLANit scheduled trip entries by its external id (GTFS TRIP_ID) */
    customIndexTracker.initialiseEntityContainer(
        RoutedTripSchedule.class, (planitScheduledTrip) -> planitScheduledTrip.getExternalId());
    /* track PLANit service nodes by external id (GTFS STOP_ID) */
    customIndexTracker.initialiseEntityContainer(ServiceNode.class, getServiceNodeToGtfsStopIdMapping());
  }

  /**
   * Reading GTFS services creates PLANit service nodes based on GTFS stop ids. When these service nodes are later
   * linked to PLANit transfer zones (which in turn are associated with a GTFS stop), the mapping from service node to
   * its underlying GTFS stop must still be available. This function provides that mapping.
   * <p>
   *   For now the mapping is purely based on the external id. If that changes, this explicit function means the
   *   process flow itself need not change
   * </p>
   *
   * @return mapping from PLANit service node to underlying source GTFS stop id
   */
  public static Function<ServiceNode, String> getServiceNodeToGtfsStopIdMapping(){
    return ServiceNode::getExternalId;
  }

  /**
   * Constructor
   *
   * @param settings to use
   * @param serviceNetwork to use
   * @param routedServices to use
   * @param handlerProfiler to use
   */
  public GtfsServicesHandlerData(
          final GtfsServicesReaderSettings settings,
          final ServiceNetwork serviceNetwork,
          final RoutedServices routedServices,
          final GtfsServicesHandlerProfiler handlerProfiler){
    super(serviceNetwork, settings);

    this.routedServices = routedServices;
    this.handlerProfiler = handlerProfiler;

    initialise(routedServices);
  }

  /**
   * Collect the routed services layer of a mode
   *
   * @param mode to collect the layer for
   * @return routed services layer, null when the mode has none
   */
  public RoutedServicesLayer getRoutedServicesLayer(Mode mode){
    return routedServiceLayerByMode.get(mode);
  }

  /**
   * Index the routed service by its external id (GTFS_ROUTE_ID)
   * @param planitRoutedService to register
   */
  public void indexByExternalId(RoutedService planitRoutedService) {
    customIndexTracker.register(RoutedService.class, planitRoutedService);
  }

  /**
   * Collect routed service by external id index
   *
   * @param externalId to collect by
   * @return found routed service
   */
  public RoutedService getRoutedServiceByExternalId(String externalId) {
    return customIndexTracker.get(RoutedService.class, externalId);
  }

  /**
   * Collect the area the run covers
   *
   * @return bounding area helper
   */
  public ProjectedBoundingAreaHelper getBoundingAreaHelper() {
    return this.boundingAreaHelper;
  }

  /**
   * Register a GTFS stop as lying within the area the run covers
   *
   * @param gtfsStopId of the stop within the area
   */
  public void registerGtfsStopWithinArea(String gtfsStopId) {
    this.gtfsStopIdsWithinArea.add(gtfsStopId);
  }

  /**
   * Verify whether the scope of GTFS stops is available, i.e. the pre-pass has run and its result not yet released
   *
   * @return true when available, false otherwise
   */
  public boolean hasGtfsStopScope() {
    return this.gtfsStopIdsWithinArea != null && !this.gtfsStopIdsWithinArea.isEmpty();
  }

  /**
   * Verify whether a GTFS stop lies within the area the run covers
   *
   * @param gtfsStopId to verify
   * @return true when within the area, false otherwise
   */
  public boolean isGtfsStopWithinArea(String gtfsStopId) {
    return this.gtfsStopIdsWithinArea.contains(gtfsStopId);
  }

  /**
   * Register a GTFS route as one whose trips are logged as they are read
   *
   * @param gtfsRouteId of the route
   */
  public void registerGtfsRouteLogged(String gtfsRouteId) {
    this.gtfsRouteIdsLogged.add(gtfsRouteId);
  }

  /**
   * Verify whether the trips of a GTFS route are logged as they are read
   *
   * @param gtfsRouteId of the route
   * @return true when logged, false otherwise
   */
  public boolean isGtfsRouteLogged(String gtfsRouteId) {
    return this.gtfsRouteIdsLogged.contains(gtfsRouteId);
  }

  /**
   * Discard the stop scope found by the pre-pass, which has served its purpose once stop times are read. With a
   * bounding area covering most of a feed it nears an entry per stop, not worth holding for the rest of the parse. The
   * set is emptied as well as dropped, so its entries are freed even where something still holds a reference to it
   */
  public void releaseGtfsStopScope() {
    this.gtfsStopIdsWithinArea.clear();
    this.gtfsStopIdsWithinArea = null;
  }

  /**
   * Mark the service leg as compatible with the given mode, and this given mode only.
   * @param parentLeg to attribute mode to
   * @param serviceLegMode to use
   */
  public void registerServiceLegMode(ServiceLeg parentLeg, Mode serviceLegMode) {
    serviceLegMapMapping.put(parentLeg, serviceLegMode);
  }

  /**
   * find mode attributed to the given service leg if any
   * @param serviceLeg to check
   * @return mode that is attached to it, or null if not mapped (yet)
   */
  public Mode getServiceLegMode(ServiceLeg serviceLeg) {
    return serviceLegMapMapping.get(serviceLeg);
  }

  /**
   * Register the distance a leg segment covers between its two stops, unless one was registered for it before
   *
   * @param legSegment to register for
   * @param shapeDistTraveled between its stops, in the unit of the feed's {@code shape_dist_traveled}
   */
  public void registerLegSegmentShapeDistTraveled(ServiceLegSegment legSegment, double shapeDistTraveled) {
    shapeDistTraveledByLegSegment.putIfAbsent(legSegment, shapeDistTraveled);
  }

  /**
   * The distance each leg segment covers between its two stops, as registered, holding on to the distances only. GTFS
   * states no unit for {@code shape_dist_traveled}, so these are in a unit yet to be inferred, see
   * {@link org.goplanit.gtfs.util.GtfsShapeDistTraveledUtils#findShapeDistTraveledUnit(java.util.Collection)}
   *
   * @return mapping from leg segment to its distance in the unit of the feed's {@code shape_dist_traveled}, null when
   *         none was registered
   */
  public Function<ServiceLegSegment, Double> getLegSegmentToShapeDistTraveledMapping() {
    return shapeDistTraveledByLegSegment::get;
  }

  /**
   * Register all active service ids, which will be cross-referenced with parsed trips. Only trips with an active
   * service id should be parsed. Active relates to the fact that the service occurs on a day for which an eligible time
   * period filter has registered (or all times on that day are deemed eligible)
   *
   * @param gtfsCalendar to register
   */
  public void registerServiceIdCalendarAsActive(GtfsCalendar gtfsCalendar) {
    this.activeGtfsServiceIdCalendars.put(gtfsCalendar.getServiceId(), gtfsCalendar);
  }

  /**
   * Verify if any service ids have been activated
   *
   * @return true when present, false otherwise
   */
  public boolean hasActiveServiceIds() {
    return !this.activeGtfsServiceIdCalendars.isEmpty();
  }

  /**
   * Verify if a service id has been activated, i.e., it occurs on a day with an active time period (note that the
   * filtering for the time period has to be done separately, so it is possible a service is active on the day, but it
   * falls outside of the chosen time period) in which case this method still returns true
   *
   * @param serviceId to check
   * @return true when deemed active on a date serviced by this service id, false otherwise
   */
  public boolean isServiceIdActivated(String serviceId) {
    return this.activeGtfsServiceIdCalendars.containsKey(serviceId);
  }

  /**
   * Verify if a service id is active AND the given departure time for that service id falls within an active time
   * period
   *
   * @param serviceId to check
   * @param departureTime to check
   * @return true when deemed active on a date serviced by this service id, false otherwise
   */
  public boolean isDepartureTimeOfServiceIdWithinEligibleTimePeriod(String serviceId, ExtendedLocalTime departureTime) {

    if(!isServiceIdActivated(serviceId)) {
      return false;
    }

    /* lambda function to apply once we have prepped our departure time and mapped it to the right reference day */
    Function<LocalTime, Boolean> isEligibleDeparture = withinDayDepartureTime -> {
      if(!getSettings().hasTimePeriodFilters()){
        /* all time accepted on the day */
        return true;
      }

      /* check filters */
      return getSettings().getTimePeriodFilters().entrySet().stream().anyMatch(
                    // period starts before or on departure time    AND period ends after or on departure time
          period -> !period.getKey().isAfter(withinDayDepartureTime) &&
                  !period.getValue().isBefore(withinDayDepartureTime));
    };

    /* same day regular case */
    var gtfsCalendar = activeGtfsServiceIdCalendars.get(serviceId);
    if(gtfsCalendar.isActiveOn(getSettings().getDayOfWeek())){


      if(departureTime.exceedsSingleDay()){
        /* not on same day due to extended time*/
        return false;
      }

      /* check filters by looking at component before midnight */
      return isEligibleDeparture.apply(departureTime.asLocalTimeBeforeMidnight());

    }
    /* preceding day special case */
    else if(gtfsCalendar.isActiveOn(getSettings().getDayOfWeek().minus(1))){
      if(!departureTime.exceedsSingleDay()){
        /* not on actual selected day due to extended time not overflowing*/
        return false;
      }

      /* check filters by looking at component after midnight which given it is on preceding day, results in the
      morning of the eligible day*/
      return isEligibleDeparture.apply(departureTime.asLocalTimeAfterMidnight());

    }else{
      getDiagnostics().registerIssue(
          GtfsEntityIssue.TRIP_CALENDAR_ACTIVE_DAY_MISMATCH, (String) null, serviceId);
      return false;
    }
  }


  /**
   * Index the service node by its external id (GTFS_STOP_ID)
   * @param planitServiceNode to register
   */
  public void indexByExternalId(ServiceNode planitServiceNode) {
    customIndexTracker.register(ServiceNode.class, planitServiceNode);
  }

  /**
   * Collect routed service by external id index
   *
   * @param externalId to collect by
   * @return found routed service
   */
  public ServiceNode getServiceNodeByExternalId(String externalId) {
    return customIndexTracker.get(ServiceNode.class, externalId);
  }

  /**
   * Index the GTFS trip by its trip id (GTFS_TRIP_ID)
   * @param gtfsTrip to register
   */
  public void indexByGtfsTripId(GtfsTrip gtfsTrip) {
    customIndexTracker.register(GtfsTrip.class, gtfsTrip);
  }

  /**
   * Collect GTFS trip by GTFS trip id
   *
   * @param gtfsTripId to collect by
   * @return found GTFS trip entity
   */
  public GtfsTrip getGtfsTripByGtfsTripId(String gtfsTripId) {
    return customIndexTracker.get(GtfsTrip.class, gtfsTripId);
  }

  /**
   * Index the PLANit schedule based trip by its external id (GTFS_TRIP_ID)
   * @param planitScheduleBasedTrip to register
   */
  public void indexByExternalId(RoutedTripSchedule planitScheduleBasedTrip) {
    customIndexTracker.register(RoutedTripSchedule.class, planitScheduleBasedTrip);
  }

  /**
   * Collect Planit scheduled trip by its external id
   *
   * @param externalId to collect PLANit trip for
   * @return found schedule based PLANit trip (null if not present)
   */
  public RoutedTripSchedule getPlanitScheduleBasedTripByExternalId(String externalId) {
    return customIndexTracker.get(RoutedTripSchedule.class, externalId);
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
  public GtfsServicesHandlerProfiler getProfiler() {
    return handlerProfiler;
  }

  /**
   * Access to GTFS services reader settings
   *
   * @return user configuration settings
   */
  @Override
  public GtfsServicesReaderSettings getSettings() {
    return ( GtfsServicesReaderSettings) super.getSettings();
  }


}
