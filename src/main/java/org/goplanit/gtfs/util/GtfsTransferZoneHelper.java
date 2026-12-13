package org.goplanit.gtfs.util;

import org.goplanit.gtfs.converter.zoning.handler.GtfsZoningHandlerData;
import org.goplanit.gtfs.entity.GtfsStop;
import org.goplanit.utils.geo.GeoContainerUtils;
import org.goplanit.utils.geo.PlanitEntityGeoUtils;
import org.goplanit.utils.geo.PlanitGraphGeoUtils;
import org.goplanit.utils.geo.PlanitJtsUtils;
import org.goplanit.utils.misc.CharacterUtils;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.TransferZoneType;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Point;

import java.util.Collection;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static org.goplanit.utils.locale.DrivingDirectionDefaultByCountry.isLeftHandDrive;
import static org.goplanit.utils.zoning.connectoid.ZoneConnectoidType.PT_VEHICLE_STOP;

/**
 * Utils class related to GTFS and PLANit transfer zone functionality
 *
 * @author markr
 */
public class GtfsTransferZoneHelper {

  /** Logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsTransferZoneHelper.class.getCanonicalName());

  /** Default constructor */
  public GtfsTransferZoneHelper(){
  }

  /**
   * Helper method to create and register a new transfer zone based on a GTFS stop
   *
   * @param gtfsStop to use
   * @param stopLocationInPlanitCrs projected location to use
   * @param type type of transfer zone
   * @param data containing state
   * @return created and registered transfer zone
   */
  public static TransferZone createAndRegisterNewTransferZone(
          GtfsStop gtfsStop, Point stopLocationInPlanitCrs, TransferZoneType type, GtfsZoningHandlerData data) {
    TransferZone transferZone = data.getZoning().getTransferZones().getFactory().registerNew(type, true);
    transferZone.setGeometry(stopLocationInPlanitCrs);

    /* external id  = GTFS stop id*/
    transferZone.setExternalId(gtfsStop.getStopId());

    /* name */
    transferZone.setName(gtfsStop.getStopName());

    /* platform name */
    transferZone.addTransferZonePlatformName(gtfsStop.getPlatformCode());

    data.getProfiler().registerCreatedTransferZone();
    data.registerCreatedTransferZone(transferZone);

    return  transferZone;
  }

  /**
   * Attach a GTFS stop to a transfer zone, the zone's side of mapping the stop to it: the stop's id added to the zone's
   * external ids unless held, the stop's name given to a zone without platform names that has no name or a shorter one,
   * and the stop's platform code added to the zone's platform names
   * <p>
   * Why: a stop the reader matches to an existing zone, and a stop moved to the zone whose connectoid its routes take,
   * mark the zone the same way, so the zone tells which stops it serves and what they are called. Recording the
   * mapping itself is the caller's.
   * </p>
   *
   * @param gtfsStop to attach
   * @param transferZone to attach it to
   */
  public static void attachGtfsStopToTransferZone(GtfsStop gtfsStop, TransferZone transferZone) {
    /* augment external id with GTFS stop id */
    if(!transferZone.getExternalId().contains(gtfsStop.getStopId())) {
      transferZone.appendExternalId(gtfsStop.getStopId());
    }

    // set transfer zone name to GTFS stop name if it has no name yet, or GTFS name is longer which is assumed
    // to be more descriptive than PLANit (except when there exist platform names because
    // in that case it is more likely that the existing data is already sufficiently detailed and GTFS stop
    // description might only partially describe the (multi-platform) stop.
    if(!transferZone.hasPlatformNames() && (!transferZone.hasName() ||
        gtfsStop.hasStopName() &&  transferZone.getName().length() < gtfsStop.getStopName().length())){
      transferZone.setName(gtfsStop.getStopName());
    }

    /* supplement platform information if any is present on GTFS but not on transfer zone so far */
    if(gtfsStop.hasPlatformCode()){
      transferZone.addTransferZonePlatformName(gtfsStop.getPlatformCode());
    }
  }

  /** extract last entry from Transfer zone external id based on comma separation
   * @param transferZone to use
   * @return last entry or empty string
   */
  public static String getLastTransferZoneExternalId(TransferZone transferZone){
    var splitExternalId = transferZone.getSplitExternalId(CharacterUtils.COMMA);
    return splitExternalId==null ? "" : splitExternalId[splitExternalId.length-1];
  }

  /**
   * Verify, based on driving direction and orientation of the access link segment(s), whether the GTFS stop is a
   * viable match for the found transfer zone in terms of being on the correct side of the road. This assumes a road
   * based stop, not rail, and that connectoids are available for the provided transfer zone to extract this from
   *
   * @param gtfsStop to verify
   * @param gtfsMode used
   * @param transferZone to verify against
   * @param data containing state
   * @param allConnectoidsMustMatch flag indicating whether we require all connectoids to be on the correct side of the
   *                                road (true), or not (false)
   * @return true when on correct side of the road, false otherwise
   */
  public static boolean isGtfsStopOnCorrectSideOfPtModeTransferZoneAccessLinkSegments(
      GtfsStop gtfsStop,
      Mode gtfsMode,
      TransferZone transferZone,
      GtfsZoningHandlerData data,
      boolean allConnectoidsMustMatch) {

    boolean leftHandDrive = isLeftHandDrive(data.getSettings().getCountryName());
    var connectoids = data.getTransferZoneConnectoids(transferZone);
    if(connectoids== null || connectoids.isEmpty()){
      LOGGER.warning(String.format("Cannot determine whether GTFS stop (%s) is on correct side of transfer zone (%s) " +
              "access links since transfer zone has no connectoids associated with it, this shouldn't happen",
              gtfsStop.getStopId(), transferZone.getXmlId()));
      return false;
    }

    /* only consider connectoids that are mode compatible */
    connectoids = connectoids.stream().filter(c ->
        c.isModeAllowed(transferZone, PT_VEHICLE_STOP, gtfsMode, false)).collect(
            Collectors.toUnmodifiableSet());
    if(connectoids.isEmpty()){
      return false;
    }

    var localProjection = PlanitJtsUtils.transformGeometry(
        gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());

    boolean success = false;
    for (var connectoid : connectoids) {
      if(!connectoid.hasAccessZoneEntry(transferZone)){
        continue;
      }
      var entry = connectoid.getAsDirectedAccessZoneEntry(transferZone, PT_VEHICLE_STOP);
      for(var accessSegment : entry.getAccessLinkSegments()){
        success = success || (localProjection!=null && leftHandDrive ==
            PlanitGraphGeoUtils.isGeometryLeftOf(localProjection, accessSegment, data.getGeoToolsInPlanitCrs()));
        if(allConnectoidsMustMatch && !success) {
          break;
        }
      }
    }
    return success;
  }

  /**
   * find the transfer zone (underlying stop locations if any) closest to the provided GTFS stop location.
   * In case the transfer zone has no stop locations registered, we use its overall geometry to match the
   * distance to the GTFS stop location.
   *
   * @param stopLocationInPlanitCrs to find closest transfer zone for
   * @param nearbyTransferZones to consider
   * @param data containing state
   * @return found closest transfer zone
   */
  public static Pair<TransferZone,Double> findTransferZoneClosestTo(
          Coordinate stopLocationInPlanitCrs,
          Collection<TransferZone> nearbyTransferZones,
          GtfsZoningHandlerData data) {

    TransferZone closest = nearbyTransferZones.iterator().next();
    if(nearbyTransferZones.size()==1) {
      return Pair.of(closest, PlanitEntityGeoUtils.getDistanceToZone(
          stopLocationInPlanitCrs, closest, data.getGeoToolsInPlanitCrs()));
    }

    /* multiple options -> use transfer zone geometry or underlying connectoid access nodes (stop locations) */
    double minDistance = Double.POSITIVE_INFINITY;
    final var allowCentroidGeometry = true;
    for(var transferZone : nearbyTransferZones) {
      var directedConnectoids = data.getTransferZoneConnectoids(transferZone);

      /* transfer zone geometry based */
      if (directedConnectoids == null || directedConnectoids.isEmpty()) {
        var planitTransferZoneStopLocation =
                transferZone.getGeometry(allowCentroidGeometry).getCentroid().getCoordinate();
        double distance = data.getGeoToolsInPlanitCrs().getDistanceInMetres(
            stopLocationInPlanitCrs, planitTransferZoneStopLocation);
        if (minDistance > distance) {
          closest = transferZone;
          minDistance = distance;
        }
      } else {
        /* connectoid access node based */
        for (var dirConnectoid : directedConnectoids) {
          var planitTransferZoneStopLocation = dirConnectoid.getReferenceVertex().getPosition().getCoordinate();
          double distance = data.getGeoToolsInPlanitCrs().getDistanceInMetres(
              stopLocationInPlanitCrs, planitTransferZoneStopLocation);
          if (minDistance > distance) {
            closest = transferZone;
            minDistance = distance;
          }
        }
      }
    }
    return Pair.of(closest,minDistance);
  }

  /**
   * Find nearby zones based on a given search radius
   * @param locationInPlanitCrs point location to search around
   * @param pointSearchRadiusMeters search radius to apply
   * @param data containing state
   * @return found transfer zones around this location (in network CRS)
   */
  public static Collection<TransferZone> findNearbyTransferZones(
          Point locationInPlanitCrs, double pointSearchRadiusMeters, GtfsZoningHandlerData data) {
    return GeoContainerUtils.queryZoneQuadtree(data.getGeoIndexedPreExistingTransferZones(), locationInPlanitCrs,
        pointSearchRadiusMeters, data.getGeoToolsInPlanitCrs());
  }
}
