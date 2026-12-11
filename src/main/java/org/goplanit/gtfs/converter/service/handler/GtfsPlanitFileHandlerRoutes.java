package org.goplanit.gtfs.converter.service.handler;

import org.goplanit.gtfs.converter.diagnostics.GtfsScopeDimension;
import org.goplanit.gtfs.enums.GtfsObjectType;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.entity.GtfsRoute;
import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.gtfs.handler.GtfsFileHandlerRoutes;
import org.goplanit.utils.service.routed.RoutedService;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.mode.Mode;

import java.util.logging.Logger;

/**
 * Handler for handling routes and populating a PLANit (Service) network and routes with the found GTFS routes
 * 
 * @author markr
 *
 */
public class GtfsPlanitFileHandlerRoutes extends GtfsFileHandlerRoutes {

  /** logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsPlanitFileHandlerRoutes.class.getCanonicalName());

  /** track internal data used to efficiently handle the parsing */
  private final GtfsServicesHandlerData data;

  /**
   * Constructor
   *
   * @param gtfsServicesHandlerData      containing all data to track and resources needed to perform the processing
   */
  public GtfsPlanitFileHandlerRoutes(final GtfsServicesHandlerData gtfsServicesHandlerData) {
    super();
    this.data = gtfsServicesHandlerData;

    PlanItRunTimeException.throwIfNull(data.getRoutedServices(),
        "Routed services not present, unable to parse GTFS routes");
    PlanItRunTimeException.throwIfNull(data.getServiceNetwork(),
        "Services network not present, unable to parse GTFS routes");
  }

  /**
   * Handle a GTFS route
   */
  @Override
  public void handle(GtfsRoute gtfsRoute) {
    data.getProfiler().registerSeenRoute(gtfsRoute.getRouteType(), gtfsRoute.getRouteId());

    /* SELECTION SCOPE: a route left out by name is none of the run's business, whatever else is true of it. The entry
     * leaving it out is recorded, as one entry can match several routes */
    var settings = data.getSettings();
    var exclusion = settings.findGtfsRouteExclusion(gtfsRoute.getShortName(), gtfsRoute.getLongName());
    boolean amongOnlyRoutesRead =
        settings.isGtfsRouteAmongOnlyRoutesRead(gtfsRoute.getShortName(), gtfsRoute.getLongName());
    if(exclusion != null || !amongOnlyRoutesRead){
      data.getDiagnostics().registerSeenOutOfScope(
          GtfsObjectType.ROUTE, GtfsScopeDimension.SELECTION, gtfsRoute.getRouteId());
      if(exclusion != null) {
        data.getDiagnostics().registerIssue(GtfsEntityIssue.ROUTE_EXCLUDED_BY_SETTINGS, gtfsRoute.getRouteType(),
            gtfsRoute.getRouteId(), exclusion.getValue());
      }else{
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.ROUTE_NOT_INCLUDED_BY_SETTINGS, gtfsRoute.getRouteType(), gtfsRoute.getRouteId());
      }
      return;
    }
    data.getDiagnostics().registerSeenWithinScope(
        GtfsObjectType.ROUTE, GtfsScopeDimension.SELECTION, gtfsRoute.getRouteId());

    /* MODAL SCOPE: the mode of a route is its own, and settles here. Its trips inherit it, a trip having no mode of
     * its own beyond the route it belongs to */
    RouteType routeType = gtfsRoute.getRouteType();
    if(routeType == null){
      /* what the route serves cannot be established, which is recorded here rather than each time the value is read */
      data.getDiagnostics().registerIssue(
          GtfsEntityIssue.ROUTE_TYPE_UNREADABLE, gtfsRoute.getRouteId(), gtfsRoute.getRouteTypeRaw());
    }
    Mode planitMode = data.getPrimaryPlanitModeIfActivated(routeType);
    if(planitMode == null){
      data.getDiagnostics().registerSeenOutOfScope(
          GtfsObjectType.ROUTE, GtfsScopeDimension.MODAL, gtfsRoute.getRouteId());
      data.getDiagnostics().registerIssue(
          GtfsEntityIssue.ROUTE_MODE_NOT_ACTIVATED, routeType, gtfsRoute.getRouteId());
      return;
    }
    data.getDiagnostics().registerSeenWithinScope(
        GtfsObjectType.ROUTE, GtfsScopeDimension.MODAL, gtfsRoute.getRouteId());

    /* obtain correct routed services layer and its current known services for our mode */
    var layer = data.getRoutedServicesLayer(planitMode);
    if(layer == null){
      data.getDiagnostics().registerIssue(
          GtfsEntityIssue.ROUTE_NO_SERVICES_LAYER_FOR_MODE, routeType, gtfsRoute.getRouteId(), planitMode, routeType);
      return;
    }
    var servicesPerMode = layer.getServicesByMode(planitMode);
    RoutedService planitRoutedService = servicesPerMode.getFactory().registerNew();

    /* XML id = internal id */
    planitRoutedService.setXmlId(planitRoutedService.getId());
    /* external id  = GTFS route_id */
    planitRoutedService.setExternalId(gtfsRoute.getRouteId());

    if(!gtfsRoute.hasValidName()){
      LOGGER.fine(String.format(
          "GTFS route with id %s has no valid name (either long or short)", gtfsRoute.getRouteId()));
    }

    /* name = GTFS short name, none when the route has none */
    if(gtfsRoute.hasShortName()) {
      planitRoutedService.setName(gtfsRoute.getShortName());
    }
    /* nameDescription = GTFS long name */
    if(gtfsRoute.hasLongName()) {
      planitRoutedService.setNameDescription(gtfsRoute.getLongName());
    }
    /* service description -> GTFS route_desc */
    if(gtfsRoute.hasRouteDescription()) {
      planitRoutedService.setServiceDescription(gtfsRoute.getRouteDescription());
    }

    /* indexed by GTFS route_id */
    data.indexByExternalId(planitRoutedService);

    /* the route's names are known here only, so its trips are logged by its GTFS route_id */
    if(settings.isActivatedLoggingForGtfsRoute(gtfsRoute.getShortName(), gtfsRoute.getLongName())){
      data.registerGtfsRouteLogged(gtfsRoute.getRouteId());
    }
  }

}
