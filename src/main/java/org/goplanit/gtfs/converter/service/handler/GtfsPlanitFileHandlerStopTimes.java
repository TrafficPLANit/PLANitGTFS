package org.goplanit.gtfs.converter.service.handler;

import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityScope;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeDimension;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeState;
import org.goplanit.gtfs.entity.GtfsStopTime;
import org.goplanit.gtfs.entity.GtfsTrip;
import org.goplanit.gtfs.enums.GtfsObjectType;
import org.goplanit.gtfs.handler.GtfsFileHandlerStopTimes;
import org.goplanit.gtfs.util.GtfsShapeDistTraveledUtils;
import org.goplanit.gtfs.util.GtfsUtils;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.service.routed.RoutedService;
import org.goplanit.utils.service.routed.RoutedTripSchedule;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.network.layer.ServiceNetworkLayer;
import org.goplanit.utils.network.layer.service.ServiceLeg;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.time.ExtendedLocalTime;

import java.util.*;
import java.util.logging.Logger;

/**
 * Handler for GTFS stop times, populating the PLANit service (network/routed services) memory model
 * <p>
 *   Prerequisites:
 *   (i) routed services and service network are available and their layers initialised, (ii) the sequence of stops
 *   per trip increases through the file, i.e., a stop with sequence 1 is always parsed before any other stop with
 *   sequence greater than 1.
 * </p>
 * <p>
 *   This handler creates schedule based trips as needed and does not yet consolidate trips with the same schedule but
 *   different departure times: each chain of stop times gets a single schedule based trip with a single departure and
 *   relative timings. So a GTFS trip corresponds 1:1 to a PLANit trip after parsing
 * </p>
 * @author markr
 *
 */
public class GtfsPlanitFileHandlerStopTimes extends GtfsFileHandlerStopTimes {

  /** logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsPlanitFileHandlerStopTimes.class.getCanonicalName());

  /**
   * Collect the issue naming why a stop time standing as given was ruled out, so that a respect accounts for what it
   * cost rather than only stating how much it cost
   *
   * @param dimension the stop time was first ruled out in
   * @return issue to register, null where the respect ruled nothing out
   */
  private static GtfsEntityIssue collectStopTimeIssueOf(final GtfsScopeDimension dimension) {
    switch (dimension) {
      case TEMPORAL:
        return GtfsEntityIssue.STOP_TIME_TRIP_NOT_ACTIVE_ON_DAY;
      case SELECTION:
        return GtfsEntityIssue.STOP_TIME_ROUTE_EXCLUDED;
      case MODAL:
        return GtfsEntityIssue.STOP_TIME_ROUTE_MODE_NOT_ACTIVATED;
      case SPATIAL:
        return GtfsEntityIssue.STOP_TIME_OUTSIDE_NETWORK_AREA;
      default:
        return null;
    }
  }

  /** track internal data used to efficiently handle the parsing */
  private final GtfsServicesHandlerData data;

  /** track found GTFS routes for stop, if stop is indicated to be tracked for passing routes */
  private final Map<String, Set<String>> uniqueRoutesForStopsIfLoggingRequired = new HashMap<>();

  /** the GTFS trip of the previous entry. For now a trip's stop times are assumed to be consecutive within the file.
   * If a GTFS file violates this, a more sophisticated way is needed: either first parse all entries and then process
   * them in order (memory intensive), or change the PLANit memory model (departures, stop ordering) while parsing.
   * The latter seems the better approach
   */
  private GtfsTrip prevStopTimeTrip;

  /**
   * Previous stop time entry to be able to construct leg segment on service network
   */
  private GtfsStopTime prevSameTripStopTime;

  /** track the GTFS trip of the previous stop time read whether or not it was taken up, a trip only taken up from the
   * first of its stop times departing within the time period the run covers */
  private GtfsTrip prevSeenTrip;

  /** whether any stop time of the previously seen GTFS trip was taken up */
  private boolean prevSeenTripTaken;

  /** whether the previously seen GTFS trip is left out: its first stop time departed outside every time period while
   * partial trips are not read, so none of its stop times is taken up */
  private boolean prevSeenTripLeftOut;

  /**
   * @return compare by ids and departure arrival time, when all equal, it is considered equal for our intents and
   *     purposes and true is returned, false otherwise
   */
  private boolean isConsideredEqual(GtfsStopTime left, GtfsStopTime right) {
    return
        left.getTripId().equals(right.getTripId()) &&
        left.getStopId().equals(right.getStopId()) &&
        left.getDepartureTime().equals(right.getDepartureTime()) &&
        left.getArrivalTime().equals(right.getArrivalTime());
  }

  /**
   * Collect or created a routed scheduled PLANit trip to populate
   *
   * @param gtfsTrip to use and find/create PLANit trip
   * @param planitRoutedService to use and find/create PLANit trip
   * @return PLANit route scheduled trip instance
   */
  private RoutedTripSchedule collectScheduledTrip(GtfsTrip gtfsTrip, RoutedService planitRoutedService) {
    RoutedTripSchedule planitTrip = data.getPlanitScheduleBasedTripByExternalId(gtfsTrip.getTripId());
    if(planitTrip == null){
      var tripsForService = planitRoutedService.getTripInfo();
      planitTrip = tripsForService.getScheduleBasedTrips().getFactory().registerNew();

      /* XML id */
      planitTrip.setXmlId(planitTrip.getId());

      /* external id = GTFS trip id*/
      planitTrip.setExternalId(gtfsTrip.getTripId());
      data.indexByExternalId(planitTrip);
    }

    return planitTrip;
  }

  /**
   * Register a new departure for the planit trip
   *
   * @param planitTrip to use
   * @param gtfsStopTime to extract info from
   * @param departureTime departure time
   */
  private void registerDeparture(
      RoutedTripSchedule planitTrip, GtfsStopTime gtfsStopTime, ExtendedLocalTime departureTime) {
    var departure = planitTrip.getDepartures().getFactory().registerNew(departureTime);

    /* XML id */
    departure.setXmlId(departure.getId());

  }

  /**
   * register a new service node on the service network for the given stop (without physical parent node) if
   * it did not exist already
   *
   * @param layer        to register on
   * @param gtfsStopTime to extract information for service node for
   * @return created or found service node
   */
  private ServiceNode collectOrRegisterServiceNode(ServiceNetworkLayer layer, GtfsStopTime gtfsStopTime) {
    var currServiceNode = data.getServiceNodeByExternalId(gtfsStopTime.getStopId());
    if(currServiceNode == null){
      currServiceNode = layer.getServiceNodes().getFactory().registerNew();

      /* XML id -> PLANit id */
      currServiceNode.setXmlId(currServiceNode.getId());
      /* external id -> GTFS stop id */
      currServiceNode.setExternalId(gtfsStopTime.getStopId());

      /* index by external id for later lookups */
      data.indexByExternalId(currServiceNode);
    }
    return currServiceNode;
  }

  /**
   * Based on the current stop time and state (previous stop) construct a new, or find and existing, service leg segment
   * on the service network that is to be used to route the trip over. Create service node for end point of leg segment
   * if need be based on GTFS_STOP_ID
   *
   * @param layer to use
   * @param serviceModeForStop the mode of the routed service that is visiting this stop
   * @param gtfsStopTime to use
   * @return found or created service leg segment
   */
  private ServiceLegSegment collectOrRegisterNetworkServiceSegment(
      ServiceNetworkLayer layer, Mode serviceModeForStop, GtfsStopTime gtfsStopTime) {
    /* service nodes */
    var prevServiceNode = data.getServiceNodeByExternalId(prevSameTripStopTime.getStopId());
    /* service node registered by GTFS_STOP_ID */
    var currServiceNode = collectOrRegisterServiceNode(layer, gtfsStopTime);

    /* service segment */
    var serviceNetworkSegment = prevServiceNode.getLegSegment(currServiceNode);
    if(serviceNetworkSegment != null && !serviceNetworkSegment.getUpstreamServiceNode().equals(prevServiceNode)){
      /* the lookup also finds a leg segment in the opposite direction, from the current stop to the previous one,
       * which this trip does not travel */
      serviceNetworkSegment = null;
    }
    if(serviceNetworkSegment!= null &&
        !this.data.getServiceLegMode(serviceNetworkSegment.getParent()).equals(serviceModeForStop)){
      /* service leg is attributed to a different mode, so likely requires different infrastructure later on, e.g., bus
       * vs tram operating on same GTFS stop. Therefore, create a separate service leg(segment) and attribute to this
       * new mode as wel will map different (physical) paths between the stops based on this mode separation */
      serviceNetworkSegment = null;
    }

    if(serviceNetworkSegment == null){
      ServiceLeg parentLeg = null;
      boolean dirPrevCur = true;
      var oppositeDirLegSegment = currServiceNode.getLegSegment(prevServiceNode);
      if(oppositeDirLegSegment != null && !oppositeDirLegSegment.getUpstreamServiceNode().equals(currServiceNode)){
        /* as above, the lookup also finds one from the previous stop to the current one, which is not the opposite */
        oppositeDirLegSegment = null;
      }
      if(oppositeDirLegSegment == null){
        parentLeg = layer.getLegs().getFactory().registerNew(prevServiceNode, currServiceNode, true);
        parentLeg.setXmlId(parentLeg.getId());
        /* external id: vertAExtId_vertBExtId */
        parentLeg.setExternalId(parentLeg.getVertexA().getExternalId()+"_"+parentLeg.getVertexB().getExternalId());
      }else{
        parentLeg = oppositeDirLegSegment.getParent();
        dirPrevCur = false;
      }
      serviceNetworkSegment = layer.getLegSegments().getFactory().registerNew(parentLeg, dirPrevCur, true);
      serviceNetworkSegment.setXmlId(serviceNetworkSegment.getId());
      /* external id: vertUpstrExtId_vertDownstrExtId */
      serviceNetworkSegment.setExternalId(
          dirPrevCur ?
              serviceNetworkSegment.getUpstreamServiceNode().getExternalId() + "_" +
                  serviceNetworkSegment.getDownstreamServiceNode().getExternalId() :
              serviceNetworkSegment.getDownstreamServiceNode().getExternalId() + "_" +
                  serviceNetworkSegment.getUpstreamServiceNode().getExternalId());
      // attach mode to service leg until we create physical link segment mapping (with the same mode)
      data.registerServiceLegMode(parentLeg, serviceModeForStop);
    }
    return serviceNetworkSegment;
  }

  /**
   * Register the distance a leg segment covers from the previous stop time of the trip to this one, when the feed gives
   * the shape distance traveled of both
   *
   * @param legSegment from the previous stop time's stop to this one's
   * @param gtfsStopTime at the downstream stop of the leg segment
   */
  private void registerLegSegmentShapeDistTraveled(ServiceLegSegment legSegment, GtfsStopTime gtfsStopTime) {
    var upstreamShapeDistTraveled =
        GtfsShapeDistTraveledUtils.parseShapeDistTraveled(prevSameTripStopTime.getShapeDistTraveled());
    var downstreamShapeDistTraveled =
        GtfsShapeDistTraveledUtils.parseShapeDistTraveled(gtfsStopTime.getShapeDistTraveled());
    if (upstreamShapeDistTraveled != null && downstreamShapeDistTraveled != null) {
      data.registerLegSegmentShapeDistTraveled(legSegment, downstreamShapeDistTraveled - upstreamShapeDistTraveled);
    }
  }

  /**
   * Drop the PLANit trip built for a GTFS trip that runs wholly beyond the area the run covers.
   * <p>
   * Its stops are all outside, so nothing of it survives to the result; otherwise it would be carried the whole way and
   * removed only once the service network is truncated. Dropping it as soon as its scope is settled spares the
   * clean-up, consolidation and truncation from handling it at all, and attributes the loss to where the trip runs,
   * not to whichever check would otherwise have failed last
   * </p>
   * <p>
   * A trip leaving the area and returning to it is left alone: it has a part worth keeping, and the truncation already
   * splits it into the partial trips that represent that
   * </p>
   *
   * @param gtfsTrip to drop when it lies wholly outside, ignored when null
   */
  private void discardTripWhenWhollyOutsideArea(final GtfsTrip gtfsTrip) {
    if(gtfsTrip == null){
      return;
    }

    /* the configured area leads: without one there is nothing the user asked to be left out, and the area derived
     * from the network is there to report against, not to parse by. Scope is established either way, so a run without
     * a configured area still reports what falls beyond the network's reach while parsing all of it */
    if(!data.getSettings().hasBoundingBoundary()){
      return;
    }

    var diagnostics = data.getDiagnostics();
    var settledScope = diagnostics.getSettledScope(
        GtfsObjectType.TRIP, GtfsScopeDimension.SPATIAL, gtfsTrip.getTripId());
    if(settledScope != GtfsEntityScope.OUT){
      return;
    }

    var planitTrip = data.getPlanitScheduleBasedTripByExternalId(gtfsTrip.getTripId());
    if(planitTrip != null){
      var planitRoutedService = data.getRoutedServiceByExternalId(gtfsTrip.getRouteId());
      if(planitRoutedService != null){
        planitRoutedService.getTripInfo().getScheduleBasedTrips().remove(planitTrip);
      }
    }

    diagnostics.registerIssue(GtfsEntityIssue.TRIP_OUTSIDE_BOUNDING_AREA, gtfsTrip.getTripId());
  }

  /**
   * Settle a GTFS trip none of whose stop times were taken up, as all of them departed outside the time period the run
   * covers, or as its first stop time did while partial trips are not read.
   * <p>
   * That time period narrows the run in time just as the chosen day does, so the trip is outside its temporal scope
   * and is named there. Settled only once the last of the trip's stop times has been seen, since a trip departing
   * outside the time period is still taken up from its first stop time within it when partial trips are read
   * </p>
   *
   * @param gtfsTrip to settle, ignored when null
   * @param taken whether any stop time of it was taken up, in which case there is nothing to settle
   */
  private void settleTripWhenNeverWithinTimePeriod(final GtfsTrip gtfsTrip, final boolean taken) {
    if(gtfsTrip == null || taken){
      return;
    }

    var diagnostics = data.getDiagnostics();
    diagnostics.registerSeenOutOfScope(
        GtfsObjectType.TRIP, GtfsScopeDimension.TEMPORAL, gtfsTrip.getTripId());
    diagnostics.registerIssue(GtfsEntityIssue.TRIP_OUTSIDE_TIME_PERIOD, gtfsTrip.getTripId());
  }

  /**
   * Settle the GTFS trip last seen, all of its stop times having been seen: as outside the time period when none of
   * them was taken up, and dropped when one was while the trip lies wholly outside the area.
   * <p>
   * Settled once, when the first stop time of the next trip is read or the feed ends. Checking the trip last taken up
   * at each stop time of a later trip instead would count it again at each stop time of a trip in between that is
   * never taken up, such as one departing before the time period
   * </p>
   */
  private void settlePrevSeenTrip() {
    settleTripWhenNeverWithinTimePeriod(prevSeenTrip, prevSeenTripTaken);
    if(prevSeenTripTaken){
      discardTripWhenWhollyOutsideArea(prevSeenTrip);
    }
  }

  /**
   * Collect where a GTFS stop time sits relative to the area the run covers, which its own stop answers and which is
   * therefore the one respect the stop times file settles without looking beyond itself
   *
   * @param gtfsStopTime to collect for
   * @return scope, not established where no stop was placed at all
   */
  private GtfsEntityScope collectStopTimeSpatialScope(final GtfsStopTime gtfsStopTime) {
    if(!data.hasGtfsStopScope()){
      return GtfsEntityScope.NOT_ESTABLISHED;
    }
    return data.isGtfsStopWithinArea(gtfsStopTime.getStopId()) ? GtfsEntityScope.IN : GtfsEntityScope.OUT;
  }

  /**
   * Settle where a GTFS stop time stands in every respect the run is narrowed by and count it there, naming the
   * respect that ruled it out where one did.
   * <p>
   * Counted against its standing, not indexed under its own id, as a feed holds millions of stop times. Where it sits
   * comes from its own stop. The day it runs, the modes it serves and whether it was asked for belong to its trip, so
   * they are taken from where that trip was settled. That standing survives the trip's own discard, as it is held
   * against the trip id, not the trip
   * </p>
   * <p>
   * The time period the run covers narrows trips, not stop times, and is settled only once every stop time of a trip
   * has been seen, so it is reported against the trip and leaves no mark here
   * </p>
   *
   * @param gtfsStopTime to settle
   * @return state it was counted at
   */
  private GtfsScopeState registerSeenStopTimeInScope(final GtfsStopTime gtfsStopTime) {
    var diagnostics = data.getDiagnostics();
    var tripState = diagnostics.getSettledState(GtfsObjectType.TRIP, gtfsStopTime.getTripId());
    if(tripState == null){
      tripState = GtfsScopeState.unsettledFor(GtfsObjectType.TRIP);
    }

    var state = GtfsScopeState.of(
        collectStopTimeSpatialScope(gtfsStopTime),
        tripState.get(GtfsScopeDimension.TEMPORAL),
        tripState.get(GtfsScopeDimension.MODAL),
        tripState.get(GtfsScopeDimension.SELECTION));
    data.getProfiler().registerSeenStopTime(state);

    var ruledOutAt = collectRespectRulingOut(state);
    if(ruledOutAt != null){
      diagnostics.registerIssue(collectStopTimeIssueOf(ruledOutAt), state, null);
    }
    return state;
  }

  /**
   * Collect the respect that ruled a stop time standing as given out of scope
   *
   * @param state the stop time stands in
   * @return respect, null where none ruled it out
   */
  private GtfsScopeDimension collectRespectRulingOut(final GtfsScopeState state) {
    var ruledOutAt = data.getDiagnostics().getReportedRespectOf(GtfsObjectType.STOP_TIME, state);
    return ruledOutAt != null && state.get(ruledOutAt) == GtfsEntityScope.OUT ? ruledOutAt : null;
  }

  /**
   * Constructor
   *
   * @param gtfsServicesHandlerData containing all data to track and resources needed to perform the processing
   */
  public GtfsPlanitFileHandlerStopTimes(final GtfsServicesHandlerData gtfsServicesHandlerData) {
    super();
    this.data = gtfsServicesHandlerData;

    PlanItRunTimeException.throwIfNull(
        data.getRoutedServices(), "Routed services not present, unable to parse GTFS stop times");
    PlanItRunTimeException.throwIfNull(
        data.getServiceNetwork(), "Services network not present, unable to parse GTFS stop times");
    // prerequisites
    PlanItRunTimeException.throwIf(data.getRoutedServices().getLayers().isEachLayerEmpty(),
        "No GTFS routes parsed yet, unable to parse GTFS stop times");

    reset();
  }


  /**
   * Settle the final GTFS trip, there being no following stop time to mark that its scope has settled
   */
  public void settleFinalTrip() {
    settlePrevSeenTrip();
  }

  /**
   * Handle a GTFS stop time for a given trip
   */
  @Override
  public void handle(GtfsStopTime gtfsStopTime) {
    /* SCOPE: settled before anything is made of the stop time, a stop time of a trip already discarded standing
     * somewhere just as one that is parsed does. Every issue below is registered against that standing, so that an
     * occurrence is reported where its stop time was counted rather than apart from it, and only where the stop time
     * was not already let go by a respect, a single stop time being accounted for once */
    var state = registerSeenStopTimeInScope(gtfsStopTime);
    boolean ruledOutOfScope = collectRespectRulingOut(state) != null;

    if(data.getDiagnostics().isDiscarded(GtfsObjectType.TRIP, gtfsStopTime.getTripId())) {
      if(!ruledOutOfScope){
        /* the trip went for a cause that is no matter of scope, which a respect therefore cannot name */
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.STOP_TIME_OF_DISCARDED_TRIP, state, gtfsStopTime.getTripId());
      }
      return;
    }

    /* PREP */
    GtfsTrip gtfsTrip = data.getGtfsTripByGtfsTripId(gtfsStopTime.getTripId());
    if(gtfsTrip == null){
      if(!ruledOutOfScope){
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.STOP_TIME_TRIP_UNRESOLVED, state, gtfsStopTime.getTripId());
      }
      return;
    }

    var planitRoutedService = data.getRoutedServiceByExternalId(gtfsTrip.getRouteId());
    if(planitRoutedService == null){
      if(!ruledOutOfScope){
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.STOP_TIME_ROUTE_UNRESOLVED, state, gtfsTrip.getTripId(),
            gtfsTrip.getRouteId(), gtfsStopTime.getStopId());
      }
      return;
    }
    /* the trip before this one has had all its stop times seen, so whether any of them fell within the time period
     * the run covers is now known, and, when one did, whether the trip ever touched the area; it is dropped here if
     * not, sparing everything downstream the work of carrying it */
    boolean isFirstStopTimeOfTrip = gtfsTrip != prevSeenTrip;
    if(isFirstStopTimeOfTrip){
      settlePrevSeenTrip();
      prevSeenTrip = gtfsTrip;
      prevSeenTripTaken = false;
      prevSeenTripLeftOut = false;
    }

    boolean logTrackedRoute = data.isGtfsRouteLogged(gtfsTrip.getRouteId());
    var layer = data.getServiceNetwork().getLayerByMode(planitRoutedService.getMode());

    /* SCOPE: where this stop sits, together with the trip's other stops, settles whether the trip was ever within the
     * area, and together with the stops of every trip on the route, whether the route was. Registered only for a trip
     * that survived the filters above, those dropped earlier never having reached the point where their scope could be
     * told. This is the only file naming both a trip and a stop, so it is the only place either can be settled */
    if(data.hasGtfsStopScope()){
      var stopScope = data.isGtfsStopWithinArea(gtfsStopTime.getStopId())
          ? GtfsEntityScope.IN : GtfsEntityScope.OUT;
      data.getDiagnostics().registerSeenPartInScope(
          GtfsObjectType.TRIP, GtfsScopeDimension.SPATIAL, gtfsStopTime.getTripId(), stopScope);
      data.getDiagnostics().registerSeenPartInScope(
          GtfsObjectType.ROUTE, GtfsScopeDimension.SPATIAL, gtfsTrip.getRouteId(), stopScope);
    }

    /* a trip left out has none of its stop times taken up, and is settled as outside the time period once its last
     * stop time has been seen */
    if(prevSeenTripLeftOut){
      return;
    }

    /* change of GTFS trip between stop times, assume current stop time is the very first stop time for the new trip */
    boolean isTripDepartureTime = false;
    if(gtfsTrip != prevStopTimeTrip){
      prevSameTripStopTime = null;
      isTripDepartureTime = true;
    }

    /* STOP_TIME - Arrival time/departure time */
    ExtendedLocalTime arrivalTime = GtfsUtils.parseGtfsTime(gtfsStopTime.getArrivalTime());
    ExtendedLocalTime departureTime = GtfsUtils.parseGtfsTime(gtfsStopTime.getDepartureTime());

    /* verify if departure time of this trip falls within eligible time window, if not, the trip is taken up from a
     * later stop time within it, or, when partial trips are not read, not at all */
    if(isTripDepartureTime &&
        !data.isDepartureTimeOfServiceIdWithinEligibleTimePeriod(gtfsTrip.getServiceId(), departureTime)){
      /* outside time period of interest for any day the trip runs, do not parse, unless maybe later stops fall in time
       * windows and we want to check that. Named once the trip's last stop time has been seen rather than here, this
       * test being met by every stop time of a trip that is never taken up */
      if(isFirstStopTimeOfTrip && !data.getSettings().isIncludePartialGtfsTripsIfStopsInTimePeriod()){
        prevSeenTripLeftOut = true;
      }
      return;
    }

    /* GTFS may contain virtually identical entries in terms of arrival departure times for the same trip and stop.
     * These are filtered here */
    if(!isTripDepartureTime && prevSameTripStopTime!= null && isConsideredEqual(gtfsStopTime, prevSameTripStopTime)){
      if(!ruledOutOfScope){
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.STOP_TIME_DUPLICATE, state,
            gtfsStopTime.getTripId(),
            gtfsStopTime.getStopId(), gtfsStopTime.getStopSequence());
      }
      return;
    }

    /* SCHEDULED TRIP */
    RoutedTripSchedule planitTrip = collectScheduledTrip(gtfsTrip, planitRoutedService);

    /* STOP_TIME - INITIAL DEPARTURE */
    if(planitTrip.getDepartures().isEmpty()){
      registerDeparture(planitTrip, gtfsStopTime, departureTime);
      /* service node registered by GTFS_STOP_ID */
      collectOrRegisterServiceNode(layer, gtfsStopTime);
    }
    /* STOP_TIME - INTERMEDIATE STOP */
    else{
      if(prevStopTimeTrip == null){
        if(!ruledOutOfScope){
          data.getDiagnostics().registerIssue(
              GtfsEntityIssue.STOP_TIME_NON_CONSECUTIVE, state, gtfsStopTime.getTripId());
        }
        return;
      }

      /* TIMING BETWEEN STOP and PREV STOP + SERVICE NETWORK UPDATE IF NEEDED (service node by GTFS_STOP_ID) */
      var serviceNetworkSegment =
          collectOrRegisterNetworkServiceSegment(layer, planitRoutedService.getMode(), gtfsStopTime);
      var duration = arrivalTime.minus(GtfsUtils.parseGtfsTime(prevSameTripStopTime.getDepartureTime()));
      var dwellTime = departureTime.minus(arrivalTime);
      if(duration.exceedsSingleDay() || dwellTime.exceedsSingleDay()){
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.TRIP_LEG_DURATION_EXCEEDS_DAY, gtfsStopTime.getTripId(),
            serviceNetworkSegment.getUpstreamServiceNode().getExternalId(),
            serviceNetworkSegment.getDownstreamServiceNode().getExternalId(), duration, dwellTime);
        return;
      }
      planitTrip.addRelativeLegSegmentTiming(
          serviceNetworkSegment, duration.asLocalTimeBeforeMidnight(), dwellTime.asLocalTimeBeforeMidnight());
      registerLegSegmentShapeDistTraveled(serviceNetworkSegment, gtfsStopTime);
    }

    if(logTrackedRoute){
      LOGGER.info(String.format("[TRACK] stop: %s, trip: %s, route: %s (%s), arrival--departure: %s -- %s",
          gtfsStopTime.getStopId(), planitTrip.getExternalId(), planitRoutedService.getName(),
          planitRoutedService.getNameDescription(), arrivalTime, departureTime));
    }
    if(data.getSettings().isLogGtfsStopRoute(gtfsStopTime.getStopId())){
      uniqueRoutesForStopsIfLoggingRequired.putIfAbsent(gtfsStopTime.getStopId(), new TreeSet<>());
      uniqueRoutesForStopsIfLoggingRequired.get(gtfsStopTime.getStopId()).add(
          "(name: " + planitRoutedService.getName()+" id: " + gtfsTrip.getRouteId()+")");
    }

    this.prevSameTripStopTime = gtfsStopTime;
    this.prevStopTimeTrip = gtfsTrip;
    this.prevSeenTripTaken = true;
  }

  /**
   * Reset
   */
  @Override
  public void reset(){
    prevSameTripStopTime = null;
    prevStopTimeTrip = null;
    prevSeenTrip = null;
    prevSeenTripTaken = false;
    prevSeenTripLeftOut = false;
    uniqueRoutesForStopsIfLoggingRequired.clear();
  }

  /**
   * All GTFS routes per tracked stop that were found to require user logging
   *
   * @return result
   */
  public Map<String, Set<String>> getUniqueRoutesForTrackedGtfsStops(){
    return uniqueRoutesForStopsIfLoggingRequired;
  }

}
