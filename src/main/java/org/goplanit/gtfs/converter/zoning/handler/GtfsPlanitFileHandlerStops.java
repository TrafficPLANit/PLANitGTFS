package org.goplanit.gtfs.converter.zoning.handler;

import org.goplanit.converter.idmapping.IdMapperFunctionFactory;
import org.goplanit.utils.graph.directed.EdgeSegment;
import org.goplanit.utils.id.ExternalIdAble;
import org.goplanit.utils.id.IdMapperType;
import org.goplanit.converter.zoning.VehicleStopConnectoidLocationOnLinkSegment;
import org.goplanit.converter.zoning.ZoningConverterUtils;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.converter.diagnostics.GtfsEntityScope;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeDimension;
import org.goplanit.gtfs.converter.diagnostics.GtfsScopeState;
import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityIssue;
import org.goplanit.gtfs.converter.diagnostics.GtfsPlanitEntityOrigin;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.entity.GtfsStop;
import org.goplanit.gtfs.enums.GtfsObjectType;
import org.goplanit.gtfs.handler.GtfsFileHandlerStops;
import org.goplanit.gtfs.util.GtfsDirectedConnectoidHelper;
import org.goplanit.gtfs.util.GtfsLinkHelper;
import org.goplanit.gtfs.util.GtfsLinkSegmentHelper;
import org.goplanit.gtfs.util.GtfsTransferZoneHelper;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.geo.*;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.mode.Mode;
import org.goplanit.utils.network.layer.MacroscopicNetworkLayer;
import org.goplanit.utils.network.layer.macroscopic.MacroscopicLink;
import org.goplanit.utils.network.layer.macroscopic.MacroscopicLinkSegment;
import org.goplanit.utils.network.layer.physical.Link;
import org.goplanit.utils.network.layer.physical.LinkSegment;
import org.goplanit.utils.network.layer.physical.Node;
import org.goplanit.utils.zoning.*;
import org.goplanit.utils.zoning.connectoid.ConnectoidUtils;
import org.goplanit.utils.zoning.connectoid.DirectedConnectoidAccessZoneEntry;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;
import org.goplanit.utils.zoning.connectoid.ZoneConnectoidType;
import org.locationtech.jts.geom.Point;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Handler for handling stops and augmenting a PLANit zoning with the found stops in the process
 * 
 * @author markr
 *
 */
public class GtfsPlanitFileHandlerStops extends GtfsFileHandlerStops {

  /** logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsPlanitFileHandlerStops.class.getCanonicalName());

  /**
   * Distance from the bounding area within which a stop is still worth naming individually, on either side of the
   * boundary: just outside it the area being drawn differently would have included the stop, just inside it the
   * network is truncated rather than absent. Beyond it, a stop belongs to another region and is only counted
   */
  private static final double MAX_DISTANCE_TO_BOUNDING_AREA_TO_REPORT_METERS = 100;

  /** how far beyond the search radius a link carrying the stop's mode is still considered to be within reach of it,
   * as a multiple of that radius, a link further out saying the network does not extend to the stop rather than that
   * the radius fell short */
  private static final double SEARCH_RADIUS_MULTIPLE_STILL_WITHIN_REACH = 5;

  private static final Function<Link, String> DEFAULT_LINK_TO_SOURCE_ID_MAPPING_FUNCTION =
          IdMapperFunctionFactory.createLinkIdMappingFunction(IdMapperType.ID);

  /**
   * Create the arguments every issue of the stop stage takes, i.e. the stop's name and location followed by whatever
   * the issue itself needs, so that a persisted occurrence identifies the stop beyond its id
   *
   * @param gtfsStop the issue concerns
   * @param issueArgs the issue's own arguments, if any
   * @return created arguments
   */
  private static Object[] createIssueArgs(final GtfsStop gtfsStop, final Object... issueArgs) {
    var args = new Object[3 + issueArgs.length];
    args[0] = gtfsStop.getStopName();
    args[1] = gtfsStop.getStopLongitude();
    args[2] = gtfsStop.getStopLatitude();
    System.arraycopy(issueArgs, 0, args, 3, issueArgs.length);
    return args;
  }

  /** data tracking during parsing */
  private final GtfsZoningHandlerData data;

  /**
   * Helper for logging
   *
   * @param gtfsStop            to use
   * @param matchedTransferZone to use
   * @param matchedConnectoid   to use
   */
  private void logGtfsStopToLinkMapping(
      final GtfsStop gtfsStop,
      final TransferZone matchedTransferZone,
      final TransferConnectoid matchedConnectoid) {

    var directedEntry = (DirectedConnectoidAccessZoneEntry)
        matchedConnectoid.getAccessZoneEntry(matchedTransferZone, ZoneConnectoidType.PT_VEHICLE_STOP);
    if(directedEntry == null){
      return;
    }
    LOGGER.info(String.format(
        "GTFS stop (%s %s %s) mapped to PLANit link(s) [%s] of existing PLANit transfer zone (%s)",
        gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsPoint(),
        directedEntry.getAccessLinkSegments().stream().map(
            EdgeSegment::getParent).distinct().map(ExternalIdAble::getIdsAsString).collect(
                Collectors.joining(",")),
        matchedTransferZone.getIdsAsString()));
  }

  /**
   * Based on GTFS stop provide eligible links for mapping based on proximity or manually overwritten alternative(s)
   *
   * @param gtfsStop                  to get eligible links for
   * @param projectedGtfsStopLocation of the GTFS stop
   * @param mode2EligibleModesMapping to consider
   * @return found nearby or overwritten link(s) as well as closest of those options
   */
  private Pair<Collection<MacroscopicLink>, MacroscopicLink> findEligibleLinkMappings(
      GtfsStop gtfsStop, Point projectedGtfsStopLocation, SortedMap<Mode, SortedSet<Mode>> mode2EligibleModesMapping) {

    MacroscopicLink closestOfNearbyLinks = null;
    Collection<MacroscopicLink> nearbyLinks = null;

    /* USER OVERWRITTEN */
    boolean suppressLogging = false;
    if(data.getSettings().hasOverwrittenGtfsStopToLinkMapping(gtfsStop.getStopId())){
      var linkIdMapping = data.getSettings().getOverwrittenGtfsStopToLinkMapping(gtfsStop.getStopId());
      var chosenLinkId = linkIdMapping.first();
      var idMapper = IdMapperFunctionFactory.createLinkIdMappingFunction(linkIdMapping.second());

      /* check mode compatible layers for existence of the link */
      for(var gtfsStopModeEntry : mode2EligibleModesMapping.entrySet()) {
        SortedSet<Mode> allEligibleModes = gtfsStopModeEntry.getValue();
        for(var eligibleMode : allEligibleModes){
          var foundLink =
                  data.getServiceNetwork().getParentNetwork().getLayerByMode(eligibleMode).getLinks().firstMatch(
                          l -> chosenLinkId.equals(idMapper.apply(l)));
          if(foundLink != null){
            closestOfNearbyLinks = foundLink;
            nearbyLinks = Collections.singleton(closestOfNearbyLinks);
            suppressLogging = true;
            break;
          }
        }
      }

      if(closestOfNearbyLinks == null){
        registerStopIssue(
          GtfsEntityIssue.STOP_OVERWRITTEN_LINK_MAPPING_NOT_FOUND, gtfsStop, chosenLinkId, linkIdMapping.second(),
            data.getSettings().getOverwrittenGtfsStopToLinkMappingReasonOrUnknown(gtfsStop.getStopId()));
      }
    }

    /* REGULAR - BASED ON PROXIMITY ONLY */
    if(closestOfNearbyLinks == null){
      // nearby links that are mode compatible with any of the eligible modes across all primary modes
      nearbyLinks = GtfsLinkHelper.findNearbyLinks(
          projectedGtfsStopLocation, data.getSettings().getGtfsStopToLinkSearchRadiusMeters(), data);
      /* what the radius held before the modes are applied tells a stop the network does not reach apart from one it
       * reaches with links the stop cannot use */
      var linksInRadius = new ArrayList<>(nearbyLinks);
      nearbyLinks.removeIf(l -> mode2EligibleModesMapping.values().stream().flatMap(Collection::stream).noneMatch(
              l::isModeAllowedOnAnySegment));
      if (nearbyLinks.isEmpty() || nearbyLinks == null) {
        registerNoAccessLinkIssue(
            gtfsStop, projectedGtfsStopLocation, mode2EligibleModesMapping, !linksInRadius.isEmpty());
        return null;
      }
      closestOfNearbyLinks = PlanitEntityGeoUtils.findPlanitEntityClosest(
          projectedGtfsStopLocation.getCoordinate(), nearbyLinks, suppressLogging, data.getGeoToolsInPlanitCrs())
          .first();
    }

    return Pair.of(nearbyLinks, closestOfNearbyLinks);
  }

  /**
   * Create the function giving a link's source id, in the form the user identified the access link nominated for a
   * GTFS stop by: the id mapper given with the nomination, or the given default when no access link was nominated
   * for the stop
   *
   * @param gtfsStop to create the function for
   * @param defaultIfNoOverwritten function to use when no access link was nominated for the stop, may be null
   * @return function giving a link's source id
   */
  private Function<Link, String> createAccessLinkToSourceIdFunctionByGtfsStop(
          GtfsStop gtfsStop, Function<Link,String> defaultIfNoOverwritten) {

    var overwrittenLinkWithIdMapper = data.getSettings().getOverwrittenGtfsStopToLinkMapping(gtfsStop.getStopId());
    boolean overrideActive = overwrittenLinkWithIdMapper != null && overwrittenLinkWithIdMapper.bothNotNull();
    if (!overrideActive) {
      return defaultIfNoOverwritten;
    }
    return IdMapperFunctionFactory.createLinkIdMappingFunction(
            overwrittenLinkWithIdMapper.second()); // sync with override
  }

  /**
   * Create the mapping from GTFS stop id to the source id of the access link the user nominated for the stop, for a
   * mode. The nominated link is looked up among the links of the mode's layer by the id the user gave for it
   *
   * @param gtfsStop to create the mapping for
   * @param mode whose layer holds the nominated link
   * @return mapping giving the nominated link's source id, null when no access link was nominated for the stop
   */
  private Function<String,String> createOverwrittenAccessLinkToSourceIdFunction(GtfsStop gtfsStop, Mode mode) {
    final var linkToSourceId = createAccessLinkToSourceIdFunctionByGtfsStop(gtfsStop, null);
    var overwrittenLinkWithIdMapper = data.getSettings().getOverwrittenGtfsStopToLinkMapping(gtfsStop.getStopId());
    boolean overrideActive = overwrittenLinkWithIdMapper != null && overwrittenLinkWithIdMapper.bothNotNull();
    if (!overrideActive) {
      return null;
    }

    //todo: if we get a lot of overrides this gets slow as it performs a linear search on
    // all links in the network per override
    final var overwrittenAccessLink =
            data.getServiceNetwork().getParentNetwork().getLayerByMode(mode).getLinks().firstMatch(
                    link -> overwrittenLinkWithIdMapper.first().equals(linkToSourceId.apply(link)));
    /* supply overwritten link's source id in functional form*/
    return (gtfsStopId) -> linkToSourceId.apply(overwrittenAccessLink);
  }

  /**
   * Per access mode the mapping from GTFS stop id to the source id of the access link the user nominated for the stop,
   * see {@link #createOverwrittenAccessLinkToSourceIdFunction(GtfsStop, Mode)}
   *
   * @param gtfsStop to create the mappings for
   * @param modes to create a mapping for
   * @return mapping per mode, null for each mode when the user nominated no access link for the stop
   */
  private Map<Mode, Function<String, String>> createOverwrittenAccessLinkToSourceIdFunctionByMode(
      GtfsStop gtfsStop, Collection<Mode> modes) {
    var functionByMode = new HashMap<Mode, Function<String, String>>();
    modes.forEach(mode -> functionByMode.put(mode, createOverwrittenAccessLinkToSourceIdFunction(gtfsStop, mode)));
    return functionByMode;
  }

  /**
   * From the provided options, select the most appropriate based on proximity, mode compatibility, relative location
   * to GTFS stop zone, and importance of the link segments. In case of track based modes either direction link segment
   * is acceptable, otherwise the correctly facing link segment is chosen.
   * <p>
   *   Based on set of eligible link segments, not links, judging a link by the distance to its geometry, see
   *   {@link ZoningConverterUtils#findMostAppropriateVehicleStopConnectoidLinkByDistanceToLinkGeometry}, as used when
   *   matching a GTFS stop to existing transfer zones. A connectoid location is checked per link segment with the
   *   nearest existing point check, honouring the access link the user nominated for the stop, and the highest capacity
   *   is preferred for road modes, dropping lower capacity access segments
   * </p>
   *
   * @param gtfsStop      under consideration
   * @param eligibleAccessModes access modes considered eligible to use
   * @param potentialLinkSegments for connectoids
   * @return most appropriate link that is found and its eligible access link segment(s), null if no compatible links
   * could be found
   */
  private Pair<MacroscopicLink, SortedSet<MacroscopicLinkSegment>>
  findAppropriateVehicleStopConnectoidLinkFromLinkSegments(
      final GtfsStop gtfsStop,
      final Collection<Mode> eligibleAccessModes,
      final Set<MacroscopicLinkSegment> potentialLinkSegments) {

    final Point projectedGtfsStopLocation = (Point) PlanitJtsUtils.transformGeometry(
            gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());

    var linkToSourceId = createAccessLinkToSourceIdFunctionByGtfsStop(
            gtfsStop, DEFAULT_LINK_TO_SOURCE_ID_MAPPING_FUNCTION);
    var overwrittenAccessLinkToSourceIdByMode =
        createOverwrittenAccessLinkToSourceIdFunctionByMode(gtfsStop, eligibleAccessModes);

    return ZoningConverterUtils.findMostAppropriateVehicleStopConnectoidLinkByDistanceToLinkGeometry(
        projectedGtfsStopLocation,
        potentialLinkSegments,
        eligibleAccessModes,
        (accessLinkSegment, accessMode) -> null !=
            ZoningConverterUtils.findConnectoidLocationForWaitingAreaOnLinkSegment(
            gtfsStop.getStopId(),
            projectedGtfsStopLocation,
            accessLinkSegment,
            linkToSourceId.apply(accessLinkSegment.getParent()),
            accessMode,
            data.getSettings().getGtfsStopToLinkSearchRadiusMeters(),
            null,
            null,
            overwrittenAccessLinkToSourceIdByMode.get(accessMode),
            data.getSettings().getCountryName(),
            data.getGeoToolsInPlanitCrs()),
        GtfsZoningReaderSettings.DEFAULT_CLOSEST_LINK_SEARCH_BUFFER_DISTANCE_M,
        data.getGeoToolsInPlanitCrs());
  }

  /**
   * From the provided options, select the most appropriate based on proximity, mode compatibility, relative location
   * to GTFS stop zone, and importance of the link segment. In case of track based modes either direction link segment
   * is acceptable, otherwise the correctly facing link segment is chosen
   * <p>
   *   Based on set of eligible links, not link segments, for a new stop: a link is judged by where the stop's
   *   connectoid would go on it, see
   *   {@link ZoningConverterUtils#findMostAppropriateVehicleStopConnectoidLinkByDistanceToConnectoidLocation} and
   *   {@link #findVehicleStopConnectoidLocationOnLinkSegment}, and the highest capacity is preferred for road modes,
   *   dropping lower capacity access segments
   * </p>
   *
   * @param gtfsStop      under consideration
   * @param eligibleAccessModes access modes considered eligible to use
   * @param eligibleLinks for connectoids
   * @return most appropriate link that is found and its eligible access link segment(s), null if no compatible links
   * could be found
   */
  private Pair<MacroscopicLink, SortedSet<MacroscopicLinkSegment>>
  findMostAppropriateVehicleStopConnectoidLinkFromLinks(
      final GtfsStop gtfsStop,
          final Collection<Mode> eligibleAccessModes,
          final Collection<MacroscopicLink> eligibleLinks) {

    final Point projectedGtfsStopLocation =
            (Point) PlanitJtsUtils.transformGeometry(gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());

    return ZoningConverterUtils.findMostAppropriateVehicleStopConnectoidLinkByDistanceToConnectoidLocation(
        findAccessLinkSegmentsForGtfsStopOnLinks(
            gtfsStop, projectedGtfsStopLocation, eligibleAccessModes, eligibleLinks),
        eligibleAccessModes,
        findVehicleStopConnectoidLocationOnLinkSegmentFor(gtfsStop, projectedGtfsStopLocation, eligibleAccessModes),
        GtfsZoningReaderSettings.DEFAULT_CLOSEST_LINK_SEARCH_BUFFER_DISTANCE_M);
  }

  /**
   * The access link segments of the given links for a new GTFS stop, see
   * {@link ZoningConverterUtils#findAccessLinkSegmentsForWaitingAreaOnLinks}, honouring the access link the user
   * nominated for the stop
   *
   * @param gtfsStop under consideration
   * @param projectedGtfsStopLocation the GTFS stop's location in the network's coordinate reference system
   * @param eligibleAccessModes access modes considered eligible to use
   * @param eligibleLinks to find access link segments on
   * @return the access link segments found, in id order
   */
  private SortedSet<MacroscopicLinkSegment> findAccessLinkSegmentsForGtfsStopOnLinks(
      final GtfsStop gtfsStop,
      final Point projectedGtfsStopLocation,
      final Collection<Mode> eligibleAccessModes,
      final Collection<MacroscopicLink> eligibleLinks) {
    var linkToSourceId =
        createAccessLinkToSourceIdFunctionByGtfsStop(gtfsStop, DEFAULT_LINK_TO_SOURCE_ID_MAPPING_FUNCTION);
    var overwrittenAccessLinkToSourceIdByMode =
        createOverwrittenAccessLinkToSourceIdFunctionByMode(gtfsStop, eligibleAccessModes);
    return ZoningConverterUtils.findAccessLinkSegmentsForWaitingAreaOnLinks(
        gtfsStop.getStopId(),
        projectedGtfsStopLocation,
        eligibleLinks,
        linkToSourceId::apply,
        eligibleAccessModes,
        overwrittenAccessLinkToSourceIdByMode::get,
        null,
        data.getSettings().getCountryName(),
        data.getGeoToolsInPlanitCrs());
  }

  /**
   * Where a new GTFS stop's connectoid would go on an access link segment, as the rule that chooses a stop's access
   * link judges a link, see
   * {@link #findVehicleStopConnectoidLocationOnLinkSegment}, honouring the access link the user nominated for the stop
   *
   * @param gtfsStop under consideration
   * @param projectedGtfsStopLocation the GTFS stop's location in the network's coordinate reference system
   * @param eligibleAccessModes access modes considered eligible to use
   * @return the connectoid location on an access link segment for an access mode, null when it has none
   */
  private BiFunction<MacroscopicLinkSegment, Mode, VehicleStopConnectoidLocationOnLinkSegment>
      findVehicleStopConnectoidLocationOnLinkSegmentFor(
          final GtfsStop gtfsStop, final Point projectedGtfsStopLocation, final Collection<Mode> eligibleAccessModes) {
    var linkToSourceId =
        createAccessLinkToSourceIdFunctionByGtfsStop(gtfsStop, DEFAULT_LINK_TO_SOURCE_ID_MAPPING_FUNCTION);
    var overwrittenAccessLinkToSourceIdByMode =
        createOverwrittenAccessLinkToSourceIdFunctionByMode(gtfsStop, eligibleAccessModes);
    return (accessLinkSegment, accessMode) -> findVehicleStopConnectoidLocationOnLinkSegment(
        gtfsStop, projectedGtfsStopLocation, accessLinkSegment, linkToSourceId.apply(accessLinkSegment.getParent()),
        accessMode, overwrittenAccessLinkToSourceIdByMode.get(accessMode));
  }

  /**
   * Find where a new GTFS stop's connectoid goes on an access link segment, see
   * {@link ZoningConverterUtils#findVehicleStopConnectoidLocationForWaitingAreaOnLinkSegment}
   *
   * @param gtfsStop whose connectoid location to find
   * @param projectedGtfsStopLocation the GTFS stop's location in the network's coordinate reference system
   * @param accessLinkSegment to find the connectoid location on
   * @param accessLinkSourceId the source id of the segment's link
   * @param accessMode the connectoid location is for
   * @param overwrittenAccessLinkToSourceId mapping from GTFS stop id to the source id of the access link the user
   *                                        nominated for the stop, may be null
   * @return the connectoid location, null when the segment has none
   */
  private VehicleStopConnectoidLocationOnLinkSegment findVehicleStopConnectoidLocationOnLinkSegment(
      GtfsStop gtfsStop,
      Point projectedGtfsStopLocation,
      MacroscopicLinkSegment accessLinkSegment,
      String accessLinkSourceId,
      Mode accessMode,
      Function<String, String> overwrittenAccessLinkToSourceId) {
    return ZoningConverterUtils.findVehicleStopConnectoidLocationForWaitingAreaOnLinkSegment(
        gtfsStop.getStopId(),
        projectedGtfsStopLocation,
        accessLinkSegment,
        accessLinkSourceId,
        accessMode,
        data.getSettings().getGtfsStopToLinkSearchRadiusMeters(),
        data.getSettings().getMaxEndNodeToIdealStopPointMeters(),
        data.getSettings().getMaxShapePointToIdealStopPointMeters(),
        null,
        null,
        overwrittenAccessLinkToSourceId,
        data.getSettings().getCountryName(),
        data.getGeoToolsInPlanitCrs());
  }


  /**
   * Match first transfer zone in collection which has a platform name that equals the GTFS stops platform code
   *
   * @param gtfsStop         to match against
   * @param transferZones    to check against
   * @param eligible         true for a transfer zone that may be matched, such as one supporting the stop's modes
   * @return found transfer zone, null if none found
   */
  private TransferZone matchByPlatform(
          GtfsStop gtfsStop, Collection<TransferZone> transferZones, Predicate<TransferZone> eligible) {
    /* platform codes should only be present when platform is part of a station */
    if(!gtfsStop.hasPlatformCode()){
      return null;
    }

    /* find transfer zone with first matching platform name */
    for(var transferZone : transferZones){
      var platformNames = transferZone.getTransferZonePlatformNames();
      if(platformNames != null &&
          platformNames.stream().anyMatch(name -> name.equalsIgnoreCase(gtfsStop.getPlatformCode())) &&
          eligible.test(transferZone)){
        return transferZone;
      }
    }

    return null;
  }

  /**
   * Match a GTFS stop to a nearby transfer zone without a connectoid for an activated mode. Such a zone has no access
   * link segments to compare, so it is matched on the stop's platform code among its platform names, see
   * {@link #matchByPlatform(GtfsStop, Collection, Predicate)}, or else on the stop's name, ignoring case, the closest
   * when several carry it
   *
   * @param gtfsStop to match
   * @param transferZonesWithoutConnectoid nearby transfer zones without a connectoid for an activated mode
   * @return matched transfer zone and the rule that identified it, both null if none matches
   */
  private Pair<TransferZone, GtfsPlanitEntityOrigin> matchTransferZoneWithoutConnectoidOnPlatformOrStopName(
      GtfsStop gtfsStop, Collection<TransferZone> transferZonesWithoutConnectoid) {
    var matchedOnPlatform = matchByPlatform(gtfsStop, transferZonesWithoutConnectoid, transferZone -> true);
    if (matchedOnPlatform != null) {
      return Pair.of(matchedOnPlatform, GtfsPlanitEntityOrigin.MATCHED_ON_PLATFORM_NAME);
    }
    if (!gtfsStop.hasStopName()) {
      return Pair.of(null, null);
    }
    var carryingStopName = transferZonesWithoutConnectoid.stream().filter(
        transferZone -> transferZone.hasName() && transferZone.getName().equalsIgnoreCase(gtfsStop.getStopName()))
        .collect(Collectors.toList());
    if (carryingStopName.isEmpty()) {
      return Pair.of(null, null);
    }
    var projectedGtfsStopLocation = (Point) PlanitJtsUtils.transformGeometry(
        gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());
    var closest = GtfsTransferZoneHelper.findTransferZoneClosestTo(
        projectedGtfsStopLocation.getCoordinate(), carryingStopName, data).first();
    return Pair.of(closest, GtfsPlanitEntityOrigin.MATCHED_ON_STOP_NAME_WITHOUT_ACCESS_LINK_SEGMENTS);
  }

  /**
   * Match first transfer zone in collection which has an access link segment for one of its directed connectoids
   * that equals the GTFS stop's preferred
   * access link segment(s)
   *
   * @param gtfsStop to match against
   * @param preferredAccessLinkSegments of the GTFS stop
   * @param transferZones to check against
   * @param maxStopToAccessNodeDistanceMeters the maximum allowed distances between GTFS stop and the access node of
   *                                          the matched access link segment
   * @return found transfer zone and its matched directed connectoid (and its access link segment) that matches the
   *          GTFS stop, null if none found
   */
  private Pair<TransferZone, TransferConnectoid> matchByAccessLinkSegments(
      final GtfsStop gtfsStop,
      final Collection<? extends LinkSegment> preferredAccessLinkSegments,
      final Collection<TransferZone> transferZones,
      final double maxStopToAccessNodeDistanceMeters) {

    TransferZone match = null;
    TransferConnectoid matchedConnectoid = null;
    for (var transferZone : transferZones) {
      var directedConnectoids = data.getTransferZoneConnectoids(transferZone);
      for (var cn : directedConnectoids) {

        if(!cn.hasAccessZoneEntry(transferZone, ZoneConnectoidType.PT_VEHICLE_STOP)){
          continue;
        }

        var connectoidZoneEntry = cn.getAsDirectedAccessZoneEntry(transferZone, ZoneConnectoidType.PT_VEHICLE_STOP);
        if(Collections.disjoint(preferredAccessLinkSegments, connectoidZoneEntry.getAccessLinkSegments())){
          continue;
        }
        /* match on link segment - proceed */
        var projectedGtfsStopLocation =
            (Point) PlanitJtsUtils.transformGeometry(gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());

        if (data.getGeoToolsInPlanitCrs().isDistanceWithinMetres(
            projectedGtfsStopLocation,
            cn.getReferenceVertex().getPosition(),
            maxStopToAccessNodeDistanceMeters)) {

          if (match != null) {
            var options = List.of(match, transferZone);
            var closestMatch = PlanitEntityGeoUtils.findPlanitEntityClosest(
                projectedGtfsStopLocation.getCoordinate(), List.of(match, transferZone), false,
                data.getGeoToolsInPlanitCrs());
            matchedConnectoid = closestMatch.first().equals(match) ? matchedConnectoid : cn;
            match = closestMatch.first();
            LOGGER.info(
                String.format(
                    "Choosing closest transfer zone %s with access node (%s) " +
                        "for matched GTFS stop %s %s (location %s), from options [%s]," +
                        " verify correctness",
                    match.getIdsAsString(),
                    cn.getReferenceVertex().getIdsAsString(),
                    gtfsStop.getStopId(),
                    gtfsStop.getStopName(), gtfsStop.getLocationAsCoord(),
                    options.stream().map(tz -> "(" + tz.getIdsAsString() + ")")
                        .collect(Collectors.joining(","))));
          } else {
            match = transferZone;
            matchedConnectoid = cn;
          }
        } else {
          LOGGER.info(
              String.format(
                  "GTFS stop %s %s (location %s) initially matched to transfer zone (%s) sharing " +
                      "same preferred access link segment, but access node too far away, match ignored",
                  gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord(),
                  transferZone.getIdsAsString()));
        }
      }
    }
    return Pair.of(match,matchedConnectoid);
  }

  /**
   * Match available transfer zones to the GTFS stop with a given number of preferred access segments. For road based
   * modes these should be a single directional segment, for track based modes they can be several (tracks have no
   * direction, so both directions are acceptable). The closest eligible transfer zones are tried in turn, checking for
   * each whether the angle between a virtual line from the zone to the road and one from the GTFS stop to the road is
   * below the given threshold. If so, the match is verified to be reachable: the access link segment of the GTFS stop
   * should be adjacent to (not the same as) a transfer zone's access link segment with acceptable angle. If so it is a
   * proper match. If only the angle matches, a warning is logged for the user to check whether it is valid.
   *
   * @param gtfsStop                          to match
   * @param gtfsStopMode                      mode of the stop
   * @param gtfsAccessSegments                GTFS stop eligible access link segments
   * @param nearbyTransferZones               to match with
   * @param maxAngleDegrees                   to allow
   * @param maxStopToAccessNodeDistanceMeters the maximum allowed distances between GTFS stop and the access node
   *                                          of the matched access link segment
   * @return matched transfer zone and connectoid, null if no valid match is found
   */
  private Pair<TransferZone, TransferConnectoid> matchByClosestAdjacentWithAcceptableAccessAngle(
      GtfsStop gtfsStop,
      Mode gtfsStopMode,
      Collection<? extends LinkSegment> gtfsAccessSegments,
      Collection<TransferZone> nearbyTransferZones,
      final double maxAngleDegrees,
      final double maxStopToAccessNodeDistanceMeters) {

    TransferZone matchedTransferZone = null;
    TransferConnectoid matchedConnectoid = null;
    final Point projectedGtfsStopLocation =
            (Point) PlanitJtsUtils.transformGeometry(
                gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());

    final boolean allowUTurn = false;
    boolean adjacentMatch = false;
    var accessLinkSegment = gtfsAccessSegments.iterator().next();
    var gtfsAzimuth= GtfsLinkSegmentHelper.getAzimuthFromLinkSegmentToCoordinate(
        accessLinkSegment, projectedGtfsStopLocation.getCoordinate(), data);
    while (!adjacentMatch && !nearbyTransferZones.isEmpty()){
      /* no match yet, ... find closest existing transfer zone and verify if angle of its access link
      segment is appropriate for our gtfs stop*/
      var currTransferZone = GtfsTransferZoneHelper.findTransferZoneClosestTo(
              projectedGtfsStopLocation.getCoordinate(), nearbyTransferZones, data).first();
      var zoneGeoCentroid = currTransferZone.getGeometry(true).getCentroid();
      if(gtfsAccessSegments.size()>1){
        break; // track based mode, so access is guaranteed on any side of stop location,
        // just select this closest stop as the match
      }

      /* verify that closest transfer zone is virtually attached to the road network roughly using the same
       virtual direction as if we were to connect
       * the gtfs stop to the nearest eligible link segment (mode and direction compatible). check by using
       azimuth and virtual line segment from these points to road network */
      var directedConnectoids = data.getTransferZoneConnectoids(currTransferZone);
      LinkSegment angleMatchAccessSegment = null;
      for (var currentZoneConnectoid : directedConnectoids) {

        // check if connectoid within acceptable distance
        if(!data.getGeoToolsInPlanitCrs().isDistanceWithinMetres(
            projectedGtfsStopLocation,
            currentZoneConnectoid.getReferenceVertex().getPosition(),
            maxStopToAccessNodeDistanceMeters)) {
          continue;
        }

        var zoneConnectoidEntry = currentZoneConnectoid.getAsDirectedAccessZoneEntry(
            currTransferZone, ZoneConnectoidType.PT_VEHICLE_STOP);
        // check if mode compatible
        if(!zoneConnectoidEntry.isModeAllowed(gtfsStopMode)){
          continue;
        }

        for(var accessSegment : zoneConnectoidEntry.getAccessLinkSegments()){
          // check angle difference between shortest zone-to-road virtual line
          double tzAzimuth = GtfsLinkSegmentHelper.getAzimuthFromLinkSegmentToCoordinate(
              (LinkSegment) accessSegment, zoneGeoCentroid.getCoordinate(), data);
          double diffAngle = PlanitJtsUtils.minDiffAngleInDegrees(gtfsAzimuth,tzAzimuth);
          if ( diffAngle < maxAngleDegrees) {
            // tentative match to register
            angleMatchAccessSegment = accessLinkSegment;
            // check adjacency. Can happen that we have no adjacency meaning either that this is a train platform
            // and we have to try the other
            // connectoids first that likely will be adjacent, or it appears to be match but it might be an anomaly
            // with close together stops in which case
            // we will log a warning after checking all other options first
            adjacentMatch = accessLinkSegment.isAdjacent(accessSegment, allowUTurn);
          }
          if(adjacentMatch){
            break;
          }
        }

        // update match - but if not adjacent keep looking for better match
        if(angleMatchAccessSegment!=null) {
          matchedTransferZone = currTransferZone;
          matchedConnectoid = currentZoneConnectoid;
        }

        if(adjacentMatch){
          break;
        }
      }

      if(!adjacentMatch){
        nearbyTransferZones.remove(currTransferZone);
      }
    }

    // notify user of a match found but preferred GTFS access link segment - while having the right angle - does
    // not appear to be directly adjacent (possibly not reachable), let user decide what to do but keep mapping
    if(matchedTransferZone!=null && !adjacentMatch){
      registerStopIssue(
          GtfsEntityIssue.STOP_PREFERRED_ACCESS_LINK_SEGMENT_NOT_ADJACENT, gtfsStop,
              matchedTransferZone.getIdsAsString(),
              matchedTransferZone.getName(),
              accessLinkSegment.getIdsAsString());
    }

    return Pair.of(matchedTransferZone, matchedConnectoid);
  }

  /**
   * Process a GTFS stop that is may be matchable to nearby existing transfer zone(s).
   * If a match is found it will provide the match, of not null is returned and a warning may be logged if appropriate
   *
   * @param gtfsStop      to create new TransferZone for
   * @param primaryGtfsStopModes PLANit modes associated with GTFS stop
   * @param nearbyTransferZones to consider
   * @return found match (not attached yet) and the rule that identified it, both null if no match is found. The mode
   *          can be the primary mode initially provided, or a compatible alternative mode
   *          that is deemed a valid alternative. If the latter is the case, the found transfer zone is not compatible
   *          with the primary mode
   */
  private Pair<TransferZone, GtfsPlanitEntityOrigin> findMatchFromExistingTransferZone(
      GtfsStop gtfsStop, final List<Mode> primaryGtfsStopModes, Collection<TransferZone> nearbyTransferZones) {
    PlanItRunTimeException.throwIfNull(gtfsStop,"GTFS stop null, this is not allowed");

    if(nearbyTransferZones.isEmpty()){
      return Pair.of(null, null);
    }

    /* a zone without a connectoid for an activated mode has no access link segments for the rules below to compare, so
     * it is only matched when they find nothing, on its platform names or its name */
    var transferZonesWithoutConnectoid = nearbyTransferZones.stream().filter(
        transferZone -> !data.hasConnectoidForActivatedMode(transferZone)).collect(Collectors.toList());
    var transferZonesWithConnectoid = nearbyTransferZones;
    if (!transferZonesWithoutConnectoid.isEmpty()) {
      transferZonesWithConnectoid = new ArrayList<>(nearbyTransferZones);
      transferZonesWithConnectoid.removeAll(transferZonesWithoutConnectoid);
    }

    TransferZone theTransferZone = null;
    GtfsPlanitEntityOrigin theOrigin = null;
    for (var primaryMode : primaryGtfsStopModes) {

      var consideredTransferZones = new ArrayList<>(transferZonesWithConnectoid);
      final boolean stopLocationDirectionSpecific = ZoningConverterUtils.isAvoidCrossTrafficForAccessMode(primaryMode);

      var allEligibleModes = data.expandWithCompatibleModes(primaryMode);

      // PRUNE STANDARD
      // prune transfer zones based on attributes that if nothing is left there is no need to inform the user
      // we can safely create new transfer zones as it is unlikely pruning is erroneous
      {
        /* remove nearby zones that are not mode compatible */
        consideredTransferZones.removeIf(tz -> data.getSupportedPtModesIn(tz, allEligibleModes).isEmpty());
        if (consideredTransferZones.isEmpty()) {
          continue;
        }

        /* remove transfer zones if no connectoids are found that reside on the correct side of the road,
        where rail is acceptable in both directions always*/
        consideredTransferZones.removeIf(
            tz -> stopLocationDirectionSpecific &&
                !GtfsTransferZoneHelper.isGtfsStopOnCorrectSideOfPtModeTransferZoneAccessLinkSegments(
                    gtfsStop, primaryMode, tz, data, false));
        if (consideredTransferZones.isEmpty()) {
          continue;
        }

        /* remove transfer zones that already have a mapping to a GTFS stop when user has indicated no joint
        mappings are allowed */
        if (data.getSettings().isDisallowGtfsStopToTransferZoneJointMapping(gtfsStop.getStopId())) {
          consideredTransferZones.removeIf(data::hasMappedGtfsStop);
        }
      }

      var modeMatch =
          findMatchingExistingTransferZoneByPlatformOrLinks(gtfsStop, primaryMode, transferZonesWithConnectoid);
      var modeTransferZone = modeMatch.first();
      if (theTransferZone != null && theTransferZone != modeTransferZone) {
        throw new PlanItRunTimeException("GTFS stop %s %s (location %s) supports multiple modes, but could not " +
                "map those to a single transfer zone, this shouldn't happen, verify correctness",
                gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord());
      }
      theTransferZone = modeTransferZone;
      theOrigin = modeMatch.second();
    }

    if (theTransferZone == null && !transferZonesWithoutConnectoid.isEmpty()) {
      var matchWithoutConnectoid =
          matchTransferZoneWithoutConnectoidOnPlatformOrStopName(gtfsStop, transferZonesWithoutConnectoid);
      theTransferZone = matchWithoutConnectoid.first();
      theOrigin = matchWithoutConnectoid.second();
    }

    if (theTransferZone == null) {
      LOGGER.fine(String.format(
          "GTFS stop %s %s (location %s) [mode(s): %s] not matched to nearby transfer zone(s) (%s), creating " +
                  "new transfer zone",
          gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord(),
              primaryGtfsStopModes.stream().map(Mode::getName).collect(Collectors.joining()),
          nearbyTransferZones.stream().map(tz -> "[" + tz.getXmlId() + ", name: " + tz.getName() + "," +
                  " ext id: " + tz.getExternalId() + "]").collect(Collectors.joining())));
    }
    return Pair.of(theTransferZone, theOrigin);
  }

  /**
   * Process a GTFS stop that is expected to be matchable to nearby existing transfer zone(s).
   * If a match is found it will provide the match, of not null is returned and a warning is logged to the user
   * if appropriate
   *
   * @param gtfsStop      to create new TransferZone for
   * @param primaryMode PLANit mode associated with GTFS stop
   * @param nearbyTransferZones to consider, note this container will be pruned if zones are not eligible
   * @return found match (not attached yet) and the rule that identified it, both null if no match is found. The mode
   *         can be the primary mode initially provided, or a compatible alternative mode that is deemed a valid
   *         alternative. If the latter is the case, the found transfer zone is not compatible with the primary mode
   */
  private Pair<TransferZone, GtfsPlanitEntityOrigin> findMatchingExistingTransferZoneByPlatformOrLinks(
          final GtfsStop gtfsStop, final Mode primaryMode, final Collection<TransferZone> nearbyTransferZones) {
    PlanItRunTimeException.throwIfNull(primaryMode,"GTFS stop's associated PLANit mode null, " +
            "this is not allowed");
    PlanItRunTimeException.throwIfNullOrEmpty(nearbyTransferZones,"No nearby transfer zones " +
            "provided, this is not allowed");

    var allEligibleModes = data.expandWithCompatibleModes(primaryMode);

    /* try to match on platform name first as it is most trustworthy... */
    var matchedTransferZone = matchByPlatform(gtfsStop, nearbyTransferZones,
        transferZone -> !data.getSupportedPtModesIn(transferZone, allEligibleModes).isEmpty());
    if(matchedTransferZone != null){
      return Pair.of(matchedTransferZone, GtfsPlanitEntityOrigin.MATCHED_ON_PLATFORM_NAME);
    }

    /* identify preferred access link (segments) for GTFS stop as if there were no existing transfer zones to
    map to, to use for matching */
    var projectedGtfsStopLocation = (Point) PlanitJtsUtils.transformGeometry(
        gtfsStop.getLocationAsPoint(),data.getCrsTransformGtfsToPlanit());
    var nearbyLinks = GtfsLinkHelper.findNearbyLinks(
        projectedGtfsStopLocation, data.getSettings().getGtfsStopToLinkSearchRadiusMeters(), data);
    if(nearbyLinks == null || nearbyLinks.isEmpty()){
      /* the same search is repeated without any match when a transfer zone is created for this stop instead, where
       * its loss is recorded, so reporting it here as well would count the same stop twice */
      LOGGER.fine(String.format("No nearby links found for GTFS stop %s within search radius of %.2fm, " +
                      "consider expanding search radius, or override to attach to any of transfer zones: %s",
          gtfsStop.getStopId(), data.getSettings().getGtfsStopToLinkSearchRadiusMeters(),
              nearbyTransferZones.stream().map(tz -> "[" + tz.getXmlId() + ", name: " + tz.getName() +
                      ", ext id: " + tz.getExternalId() + "]").collect(Collectors.joining())));
      return Pair.of(null, null);
    }

    /* filter nearby links based on the transfer zone links that are deemed possibly compatible */
    var transferZoneAccessLinkSegments = (Set<MacroscopicLinkSegment>) nearbyTransferZones.stream().flatMap(
        tz -> data.getTransferZoneConnectoids(tz).stream()).flatMap(
        TransferConnectoid::getExplicitAccessLinkSegmentsStream).collect(Collectors.toSet());
    if(transferZoneAccessLinkSegments.isEmpty()){
      /* all nearby transfer zone access links are too far, so unlikely they make sense to use */
      registerStopIssue(
          GtfsEntityIssue.STOP_NEARBY_TRANSFER_ZONE_WITHOUT_ACCESS_SEGMENTS, gtfsStop);
      return Pair.of(null, null);
    }

    /* find best option from provided options. In this case we do allow upstream extreme nodes of an access
    link segment, the reason being
    * that we ideally do not want to create */
    var desiredAccessResult = findAppropriateVehicleStopConnectoidLinkFromLinkSegments(
        gtfsStop, allEligibleModes, transferZoneAccessLinkSegments);
    if(desiredAccessResult == null){
      LOGGER.info(String.format("GTFS stop (%s %s %s, mode: %s) access Links [%s] of nearby transfer zones" +
                      " [%s] incompatible/too far, creating new transfer zone instead (unless indicated otherwise) ",
          gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsPoint(),
              allEligibleModes.stream().map(m -> m.getPredefinedModeType().toString()).collect(
                      Collectors.joining(",")),
          transferZoneAccessLinkSegments.stream().map(l -> l.getParent().getIdsAsString()).distinct().collect(
                  Collectors.joining(",")),
          nearbyTransferZones.stream().map(tz -> "("+tz.getIdsAsString()+")").collect(
                  Collectors.joining(","))));
      return Pair.of(null, null);
    }

    /* try to match based on preferred access link segments versus used access link segments by existing nearby
    transfer zones ensure that actual access node is within acceptable
     * distance as well, e.g., if too far away the access link segment is too long and transfer zone considered
     not close enough, given it is a match on the link segment, we allow for a little more distance,
     * namely the allowed distance to a transfer zone + the allowed distance from transfer zone(stop) to the road */
    final var maxStopToAccessNodeDistanceMeters = data.getSettings().getGtfsStopToTransferZoneSearchRadiusMeters() +
            data.getSettings().getGtfsStopToLinkSearchRadiusMeters();
    var matchedTransferZoneAndConnectoid = matchByAccessLinkSegments(
        gtfsStop, desiredAccessResult.second(), nearbyTransferZones, maxStopToAccessNodeDistanceMeters);

    matchedTransferZone = matchedTransferZoneAndConnectoid.first();
    var matchedConnectoid = matchedTransferZoneAndConnectoid.second();
    if(matchedTransferZone != null){

      /* pinpointed to link(s), log if required */
      if(data.getSettings().isLogGtfsStopToLinkMapping(gtfsStop.getStopId())){
        logGtfsStopToLinkMapping(gtfsStop, matchedTransferZone, matchedConnectoid);
      }
      return Pair.of(matchedTransferZone, GtfsPlanitEntityOrigin.MATCHED_ON_ACCESS_LINK_SEGMENT);
    }

    /* try to match based on closeness and an acceptable angle difference between a virtual transferzone-to-road-line
    and virtual GTFS stop-to-road line */
    final double maxAngleDegrees = 100;
    var matchedResult = matchByClosestAdjacentWithAcceptableAccessAngle(
        gtfsStop, primaryMode, desiredAccessResult.second(), nearbyTransferZones, maxAngleDegrees,
            maxStopToAccessNodeDistanceMeters);
    matchedTransferZone = matchedResult.first();

    /* when road mode, we would expect only a single mapping, log info when we find multiple to let user verify*/
    if (data.hasMappedGtfsStop(matchedTransferZone) && primaryMode.isRoadMode()) {
      var earlierMappedStop =
              data.getMappedGtfsStop(GtfsTransferZoneHelper.getLastTransferZoneExternalId(matchedTransferZone));
      registerStopIssue(
          GtfsEntityIssue.STOP_TRANSFER_ZONE_SHARED_WITH_OTHER_STOP, gtfsStop,
              matchedTransferZone.getIdsAsString(),
              earlierMappedStop.getStopId(),
              earlierMappedStop.getStopName(),
              earlierMappedStop.getLocationAsCoord());
    }

    /* pinpointed to transfer zone as a whole, log all connectoid links if required */
    if(data.getSettings().isLogGtfsStopToLinkMapping(gtfsStop.getStopId())){
      logGtfsStopToLinkMapping(gtfsStop, matchedTransferZone, matchedConnectoid);
    }

    return Pair.of(
        matchedTransferZone,
        matchedTransferZone != null ? GtfsPlanitEntityOrigin.MATCHED_ON_CLOSEST_ACCEPTABLE_ANGLE : null);
  }

  /**
   * Create the connectoids of a GTFS stop at its position, for a transfer zone it was matched to that has no
   * connectoid for an activated mode, or else for a new transfer zone created for it. The zone is used, or created,
   * once an access link segment is found, as long as the stop falls within the network's bounding box and resides
   * within acceptable distance of PLANit network links
   *
   * @param gtfsStop to create the connectoids for
   * @param primaryGtfsStopModes primary PLANit modes associated with GTFS stop
   * @param matchedTransferZone the stop was matched to without a connectoid, null to create a new transfer zone
   * @param transferZoneType of the new transfer zone, when one is created
   * @return the transfer zone, matched or created (if any, may be null if not found)
   */
  private TransferZone createStopConnectoidsForTransferZoneOrNewOne(
      GtfsStop gtfsStop, final List<Mode> primaryGtfsStopModes, TransferZone matchedTransferZone,
      TransferZoneType transferZoneType) {
    PlanItRunTimeException.throwIfNull(gtfsStop,"GTFS stop null, this is not allowed");
    PlanItRunTimeException.throwIfNull(primaryGtfsStopModes,
            "GTFS stop's associated PLANit mode(s) is/are null, this is not allowed");

    SortedMap<Mode, SortedSet<Mode>> mode2EligibleModesMapping = new TreeMap<>();
    primaryGtfsStopModes.forEach( m -> mode2EligibleModesMapping.put(m, data.expandWithCompatibleModes(m)));

    var projectedGtfsStopLocation = (Point) PlanitJtsUtils.transformGeometry(
        gtfsStop.getLocationAsPoint(),data.getCrsTransformGtfsToPlanit());
    var eligibleLinksAndClosest =
        findEligibleLinkMappings(gtfsStop, projectedGtfsStopLocation, mode2EligibleModesMapping);
    if(eligibleLinksAndClosest == null){
      return null;
    }
    MacroscopicLink closestOfNearbyLinks = eligibleLinksAndClosest.second();
    Collection<MacroscopicLink> nearbyLinks = eligibleLinksAndClosest.first();

    TransferZone transferZone = null;
    boolean connectoidsCreated = false;
    /* per mode reason for not reaching the network, reported only if no mode succeeded, since a mode failing while
     * another carries the stop onto the network costs nothing */
    var issueByFailedMode = new TreeMap<Mode, GtfsEntityIssue>();
    /* for each mode obtain the necessary information to create connectoid (if deemed valid) */
    for(var gtfsStopMode : primaryGtfsStopModes){
      /* make sure we consider all eligible modes compatible with the primary GTFS stop mode when identifying
      possible connectoid locations */
      SortedSet<Mode> allEligibleModes = mode2EligibleModesMapping.get(gtfsStopMode);

      /* preferred access link segment for GTFS stop-mode combination */
      var accessResult = findMostAppropriateVehicleStopConnectoidLinkFromLinks(gtfsStop, allEligibleModes, nearbyLinks);
      if(accessResult == null){
        issueByFailedMode.put(gtfsStopMode, GtfsEntityIssue.STOP_MODE_WITHOUT_ACCESS_LINK);
        continue;
      }

      /* inform user if found location resides on link that is not closest to the GTFS stop, as this might pinpoint
      to the GTFS stop being located on - for example the wrong side of the road, in which case it should be
      overwritten by the user (which is only possible if they are provided with the information to do so */
      boolean chosenNonClosestLink = false;
      if(!closestOfNearbyLinks.equals(accessResult.first())){
        chosenNonClosestLink = true; // postpone warning until we know
      }

      final var linkWithIdMapper = data.getSettings().getOverwrittenGtfsStopToLinkMapping(gtfsStop.getStopId());
      boolean linkOverrideActive = linkWithIdMapper != null && linkWithIdMapper.bothNotNull();

      Node accessNode = extractConnectoidAccessNode(
          gtfsStop, projectedGtfsStopLocation, accessResult, gtfsStopMode, allEligibleModes, linkOverrideActive);
      if(accessNode == null){
        issueByFailedMode.put(gtfsStopMode, GtfsEntityIssue.STOP_MODE_WITHOUT_CONNECTOID_LOCATION);
        continue;
      }

      /* some potentially valid connectoid found --> proceed */
      if(chosenNonClosestLink && !linkOverrideActive){
        data.getDiagnostics().registerIssue(
            GtfsEntityIssue.STOP_POSSIBLY_ON_WRONG_SIDE_OF_ROAD, gtfsStopMode.getPredefinedModeType(),
            gtfsStop.getStopId(),
            createIssueArgs(
                gtfsStop,
                accessResult.first().getIdsAsString(),
                accessResult.first().getName(),
                closestOfNearbyLinks.getIdsAsString()));
      }
      var networkLayer = data.getServiceNetwork().getParentNetwork().getLayerByMode(gtfsStopMode);
      Collection<LinkSegment> accessLinkSegments = findConnectoidAccessLinkSegments(
          gtfsStop, projectedGtfsStopLocation, accessNode, gtfsStopMode, linkOverrideActive);

      /* the matched transfer zone, or else a new one, once an access link segment is known */
      if(transferZone == null && accessLinkSegments !=null && matchedTransferZone != null) {
        transferZone = matchedTransferZone;
      } else if(transferZone == null && accessLinkSegments !=null) {
        transferZone = GtfsTransferZoneHelper.createAndRegisterNewTransferZone(
                gtfsStop, projectedGtfsStopLocation, transferZoneType, data);
        if (data.getSettings().isLogCreatedGtfsZones()) {
          LOGGER.info(String.format(
              "GTFS stop %s %s at location %s triggered creation of new PLANit Transfer zone %s %s",
              gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord().toString(),
                  transferZone.getXmlId(), transferZone.hasName() ? transferZone.getName() : ""));
        }
      }

      /* register connectoid for each stop-mode combinations selected access link segment on PLANit network/zoning */
      if(accessLinkSegments != null) {
        var results = createAndRegisterStopConnectoids(
            transferZone, networkLayer, accessNode, accessLinkSegments, allEligibleModes);
        connectoidsCreated = connectoidsCreated || !results.isEmpty();
      }
    }

    boolean inOrNearBoundingArea = data.getBoundingAreaHelper().isNearPartlyOrWhollyWithinBoundaryArea(
        gtfsStop.getLocationAsPoint(), MAX_DISTANCE_TO_BOUNDING_AREA_TO_REPORT_METERS, true);


    if(transferZone == null) {
      /* one discard for the stop, distinguishing a network truncated by the requested area from a stop that could not
       * be attached while sitting well inside it */
      registerStopIssue(
          inOrNearBoundingArea
              ? GtfsEntityIssue.STOP_UNMAPPED_AT_BOUNDING_AREA_EDGE
              : GtfsEntityIssue.STOP_NO_CONNECTOID_LOCATION,
          gtfsStop,
          String.format("%.2f", data.getBoundingAreaHelper().calculateProjectedDistanceToBoundingPolygon(
              gtfsStop.getLocationAsPoint(), true)),
          nearbyLinks.stream().map(l -> "(" + l.getIdsAsString() + ")").collect(Collectors.joining(",")));

      /* now that the stop is known to be lost, the modes that failed to reach the network are worth naming */
      issueByFailedMode.forEach(
          (failedMode, modeIssue) -> registerStopIssue(modeIssue, gtfsStop, failedMode.getName()));
    }
    if(transferZone != null && !connectoidsCreated){
      registerStopIssue(
          GtfsEntityIssue.STOP_NO_ACCESS_CONNECTOID_CREATED, gtfsStop,
          primaryGtfsStopModes.stream().map(Mode::getName).collect(Collectors.joining(",")));
    }

    if(data.getSettings().isLogGtfsStopToLinkMapping(gtfsStop.getStopId()) && connectoidsCreated ){
      final var finalTz = transferZone;
      data.getTransferZoneConnectoids(transferZone).forEach(
          cn -> logGtfsStopToLinkMapping(gtfsStop, finalTz, cn));
    }

    return transferZone;
  }

  /**
   * Extract the access node of a GTFS stop's vehicle stop connectoid on its chosen access link: the connectoid location
   * on the link's access link segments, see {@link GtfsDirectedConnectoidHelper#chooseVehicleStopConnectoidLocation},
   * for the first eligible mode that has one, then the access node there, the link's end node or else a new node with
   * the link broken at it. The caller attaches the stop's transfer zone to the network by a connectoid on this node and
   * the access link segments at it, see {@link #findConnectoidAccessLinkSegments}
   * <p>
   * Why: finding the access node on a link already chosen is the same work whether the link is a new stop's, or the
   * link of the other direction a stop connected in one direction only gains, see {@link #connectInOtherDirection}, so
   * both extract it here. For example, a stop beside one-way track 3 m from the end node of its link reuses that node,
   * while one beside the middle of a long link breaks the link there.
   * </p>
   *
   * @param gtfsStop whose connectoid access node to extract
   * @param projectedGtfsStopLocation the GTFS stop's location in the network's coordinate reference system
   * @param accessResult the chosen access link with its access link segments
   * @param gtfsStopMode the mode the connectoid is for
   * @param allEligibleModes the modes compatible with it, tried in turn for a connectoid location
   * @param linkOverrideActive whether the user nominated the stop's access link
   * @return the access node, null when no connectoid location is found
   */
  private Node extractConnectoidAccessNode(
      GtfsStop gtfsStop,
      Point projectedGtfsStopLocation,
      Pair<MacroscopicLink, SortedSet<MacroscopicLinkSegment>> accessResult,
      Mode gtfsStopMode,
      SortedSet<Mode> allEligibleModes,
      boolean linkOverrideActive) {

    var linkToSourceId =
        createAccessLinkToSourceIdFunctionByGtfsStop(gtfsStop, DEFAULT_LINK_TO_SOURCE_ID_MAPPING_FUNCTION);

    /* find connectoid location for first acceptable stop-mode combination, chosen among all candidate access
     * segments, see GtfsDirectedConnectoidHelper#chooseVehicleStopConnectoidLocation */
    Point connectoidLocation = null;
    final String accessLinkSourceId = linkToSourceId.apply(accessResult.first());

    for(var currEligibleMode : allEligibleModes) {

      /* if there is an override for this GTFS stop -> construct the function mapping needed on-the-fly */
      final Function<String, String> overwrittenForMode = linkOverrideActive ?
          createOverwrittenAccessLinkToSourceIdFunction(gtfsStop, currEligibleMode) : null;

      connectoidLocation = GtfsDirectedConnectoidHelper.chooseVehicleStopConnectoidLocation(
          projectedGtfsStopLocation,
          accessResult.second(),
          accessLinkSegment -> {
            var locationOnSegment = findVehicleStopConnectoidLocationOnLinkSegment(
                gtfsStop, projectedGtfsStopLocation, accessLinkSegment, accessLinkSourceId, currEligibleMode,
                overwrittenForMode);
            return locationOnSegment == null ? null : locationOnSegment.getLocation();
          },
          currEligibleMode,
          data.getSettings().getMaxEndNodeToIdealStopPointMeters(),
          data.getGeoToolsInPlanitCrs());

      if (connectoidLocation != null) {
        break;
      }
    }
    if(connectoidLocation == null || connectoidLocation.isEmpty()){
      return null;
    }

    /* create access node and break links if needed */
    var networkLayer = data.getServiceNetwork().getParentNetwork().getLayerByMode(gtfsStopMode);
    return GtfsLinkHelper.extractNodeByLinkGeometryLocation(
        connectoidLocation, accessResult.first() /* access link */, networkLayer, data).first();
  }

  /**
   * Find the access link segments of a GTFS stop's vehicle stop connectoid at its access node: the entry segments of
   * any link at the node, on the stop's side of the road when the mode must avoid crossing traffic, see
   * {@link ZoningConverterUtils#findAccessEntryLinkSegmentsForWaitingAreaAtNode}. When the access node is the start of
   * the access link segment, these are the segments of other links that lead onto it. The link the user nominated for
   * the stop is looked up in the mode's network layer, the layer of the access node
   *
   * @param gtfsStop whose connectoid access link segments to find
   * @param projectedGtfsStopLocation the GTFS stop's location in the network's coordinate reference system
   * @param accessNode of the connectoid, see {@link #extractConnectoidAccessNode}
   * @param gtfsStopMode the mode the connectoid is for
   * @param linkOverrideActive whether the user nominated the stop's access link
   * @return the access link segments, null when none qualify
   */
  private Collection<LinkSegment> findConnectoidAccessLinkSegments(
      GtfsStop gtfsStop,
      Point projectedGtfsStopLocation,
      Node accessNode,
      Mode gtfsStopMode,
      boolean linkOverrideActive) {
    return ZoningConverterUtils.findAccessEntryLinkSegmentsForWaitingAreaAtNode(
        gtfsStop.getStopId(),
        projectedGtfsStopLocation,
        accessNode,
        link -> true,
        gtfsStopMode,
        data.getSettings().getCountryName(),
        ZoningConverterUtils.isAvoidCrossTrafficForAccessMode(gtfsStopMode),
        linkOverrideActive ? createOverwrittenAccessLinkToSourceIdFunction(gtfsStop, gtfsStopMode) : null,
        null,
        data.getGeoToolsInPlanitCrs());
  }

  /**
   * Create and register the vehicle stop connectoids of a transfer zone at an access node, for the eligible modes every
   * one of its access link segments allows, see
   * {@link GtfsDirectedConnectoidHelper#createAndRegisterDirectedConnectoids}
   *
   * @param transferZone the connectoids serve
   * @param networkLayer of the access node
   * @param accessNode the connectoids are at
   * @param accessLinkSegments arriving at the access node
   * @param allEligibleModes the modes to allow, of which those not every access link segment allows are removed
   * @return the connectoids created
   */
  private Collection<TransferConnectoid> createAndRegisterStopConnectoids(
      TransferZone transferZone,
      MacroscopicNetworkLayer networkLayer,
      Node accessNode,
      Collection<LinkSegment> accessLinkSegments,
      SortedSet<Mode> allEligibleModes) {
    // only retain those that also are supported on the found access link segment
    allEligibleModes.removeIf(m -> accessLinkSegments.stream().anyMatch(ls -> !ls.isModeAllowed(m)));
    return GtfsDirectedConnectoidHelper.createAndRegisterDirectedConnectoids(
        transferZone,
        networkLayer,
        ZoneConnectoidType.PT_VEHICLE_STOP,
        accessNode,
        accessLinkSegments,
        allEligibleModes,
        data);
  }

  /**
   * Connect a GTFS stop's transfer zone in the other direction too when it is connected in one direction only for the
   * given mode: with the directions it is connected in, see
   * {@link ZoningConverterUtils#findDirectionsIfConnectedOneWayOnly}, the rule that chooses a stop's access link looks
   * for track running opposite near the GTFS stop, see
   * {@link ZoningConverterUtils#findVehicleStopConnectoidLinkOppositeTo}, and the zone gains a connectoid on the link
   * it finds as a new GTFS stop's zone does, keeping its connectoids. The candidates are the access link segments of
   * the links within the GTFS stop to link search radius
   * <p>
   * Why: on one-way track one connectoid serves one direction only, so vehicles of the other direction would go round
   * to reach the stop.
   * </p>
   *
   * @param gtfsStop whose transfer zone is known
   * @param transferZone the GTFS stop is attached to, matched or created
   * @param gtfsStopMode the primary mode to connect
   */
  private void connectInOtherDirection(GtfsStop gtfsStop, TransferZone transferZone, Mode gtfsStopMode) {
    var connectoids = data.getTransferZoneConnectoids(transferZone);
    if(connectoids == null || connectoids.isEmpty()) {
      return;
    }
    var connected = ConnectoidUtils.findAccessLinkSegmentsAllowing(
        connectoids, transferZone, ZoneConnectoidType.PT_VEHICLE_STOP, gtfsStopMode);
    var geoUtils = data.getGeoToolsInPlanitCrs();
    var directions = ZoningConverterUtils.findDirectionsIfConnectedOneWayOnly(connected, gtfsStopMode, geoUtils);
    if(directions == null) {
      return;
    }

    var projectedGtfsStopLocation = (Point) PlanitJtsUtils.transformGeometry(
        gtfsStop.getLocationAsPoint(), data.getCrsTransformGtfsToPlanit());
    var eligibleModes = data.expandWithCompatibleModes(gtfsStopMode);
    double buffer = GtfsZoningReaderSettings.DEFAULT_CLOSEST_LINK_SEARCH_BUFFER_DISTANCE_M;
    double maxMeters = ZoningConverterUtils.findMetersFromWaitingAreaCentreToNearestAccessNode(
        projectedGtfsStopLocation, connected, geoUtils) + buffer;
    var otherDirection = ZoningConverterUtils.findVehicleStopConnectoidLinkOppositeTo(
        directions,
        findAccessLinkSegmentsForGtfsStopOnLinks(gtfsStop, projectedGtfsStopLocation, eligibleModes,
            GtfsLinkHelper.findNearbyLinks(
                projectedGtfsStopLocation, data.getSettings().getGtfsStopToLinkSearchRadiusMeters(), data)),
        gtfsStopMode,
        findVehicleStopConnectoidLocationOnLinkSegmentFor(gtfsStop, projectedGtfsStopLocation, eligibleModes),
        buffer,
        maxMeters,
        geoUtils);
    if(otherDirection == null) {
      return;
    }

    var accessNode = extractConnectoidAccessNode(
        gtfsStop, projectedGtfsStopLocation, otherDirection, gtfsStopMode, eligibleModes, false);
    if(accessNode == null) {
      return;
    }
    var accessLinkSegments = findConnectoidAccessLinkSegments(
        gtfsStop, projectedGtfsStopLocation, accessNode, gtfsStopMode, false);
    if(accessLinkSegments == null) {
      return;
    }
    var created = createAndRegisterStopConnectoids(
        transferZone, data.getServiceNetwork().getParentNetwork().getLayerByMode(gtfsStopMode),
        accessNode, accessLinkSegments, eligibleModes);
    if(!created.isEmpty()) {
      registerStopIssue(GtfsEntityIssue.STOP_CONNECTED_IN_OTHER_DIRECTION, gtfsStop, transferZone.getIdsAsString(),
          otherDirection.first().getIdsAsString());
    }
  }

  /* Update connectoid mode support to secondary modes for the GTFS stop's primary modes that we matched to
   * this transfer zone. Useful in case the primary mode of GTFS is not supported by the physical network
   * (but the secondary one is)
   *
   * @param theTransferZone to use
   * @param type the type filter
   * @param primaryGtfsStopModes gtfs stop's primary supported modes to base all eligible modes on
   */
  private void updateTransferZoneConnectoidSecondaryCompatibleModes(
          TransferZone theTransferZone, ZoneConnectoidType type, List<Mode> primaryGtfsStopModes) {
    for(var connectoid : data.getTransferZoneConnectoids(theTransferZone)){
      for(var primaryMode : primaryGtfsStopModes) {
        var allEligibleModes = data.expandWithCompatibleModes(primaryMode);

        /* add support for all (secondary) modes that are also supported by the access link segments
         of the connectoid's zone/type combination */
        if(!connectoid.hasAccessZoneEntry(theTransferZone, type)){
          data.getProfiler().getPlanitEntityDiagnostics().registerIssue(
              GtfsPlanitEntityIssue.CONNECTOID_WITHOUT_ACCESS_ZONE_ENTRY,
              String.valueOf(connectoid.getId()),
              String.format("%s, transfer zone %s",
                  connectoid.getIdsAsString(), theTransferZone.getIdsAsString()));
          return;
        }
        var entry = connectoid.getAccessZoneEntry(theTransferZone, type);
        if(!(entry instanceof DirectedConnectoidAccessZoneEntry)){
          return;
        }
        var directedEntry = (DirectedConnectoidAccessZoneEntry)entry;

        for(var accessSegment : directedEntry.getAccessLinkSegments()) {
          allEligibleModes.stream().filter(
              m1 -> ((MacroscopicLinkSegment)accessSegment).isModeAllowed(m1)).forEach(m2 -> {
            directedEntry.addAllowedModes(m2);
              data.registerTransferZoneToConnectoidMode(theTransferZone, type, connectoid, m2);
          });
        }
      }
    }
  }


  /**
   * Register why no access link could be found for the stop, decided by how far away the nearest link carrying its
   * mode lies. A radius that fell just short, a network carrying no such mode where the stop is, and a network not
   * extending to the stop at all are three different things, and only the first two are the parse falling short of
   * what it was given
   *
   * @param gtfsStop concerned
   * @param projectedGtfsStopLocation of the stop in the network's CRS
   * @param mode2EligibleModesMapping the modes the stop is to be reachable by
   * @param hasLinksInRadiusWithoutStopMode whether the radius did hold links, none of them carrying the stop's modes
   */
  private void registerNoAccessLinkIssue(
      final GtfsStop gtfsStop, final Point projectedGtfsStopLocation,
      final Map<Mode, ? extends Collection<Mode>> mode2EligibleModesMapping,
      final boolean hasLinksInRadiusWithoutStopMode) {

    /* only for a stop that found nothing, so what it costs is confined to those and is what settles their reporting */
    double withinReachMeters =
        data.getSettings().getGtfsStopToLinkSearchRadiusMeters() * SEARCH_RADIUS_MULTIPLE_STILL_WITHIN_REACH;
    var withinReach = GtfsLinkHelper.findNearbyLinks(projectedGtfsStopLocation, withinReachMeters, data);
    if(withinReach != null) {
      withinReach.removeIf(l -> mode2EligibleModesMapping.values().stream().flatMap(Collection::stream).noneMatch(
          l::isModeAllowedOnAnySegment));
    }

    if(withinReach != null && !withinReach.isEmpty()){
      var closest = PlanitEntityGeoUtils.findPlanitEntityClosest(
          projectedGtfsStopLocation.getCoordinate(), withinReach, true, data.getGeoToolsInPlanitCrs());
      if(closest != null && closest.second() != null && closest.second() <= withinReachMeters){
        registerStopIssue(
            GtfsEntityIssue.STOP_MODE_COMPATIBLE_LINK_BEYOND_SEARCH_RADIUS, gtfsStop,
            String.format("%.0f", closest.second()));
        return;
      }
    }

    registerStopIssue(
        hasLinksInRadiusWithoutStopMode
            ? GtfsEntityIssue.STOP_NEARBY_LINKS_WITHOUT_STOP_MODE
            : GtfsEntityIssue.STOP_OUTSIDE_NETWORK_COVERAGE,
        gtfsStop);
  }

  /**
   * Attach the GTFS stop to the given transfer zone, reporting the zone it displaces where it had one
   *
   * @param gtfsStop to attach
   * @param transferZone to attach to
   */
  private void attachToTransferZone(GtfsStop gtfsStop, TransferZone transferZone) {
    attachToTransferZone(gtfsStop, transferZone, true);
  }

  /**
   * Attach the GTFS stop to the given transfer zone
   *
   * @param gtfsStop to attach
   * @param transferZone to attach to
   * @param reportDisplacedTransferZone whether to report the zone the stop was mapped to before, if any, which a
   *          caller mapping the stop to several zones in turn reports for itself once it has settled on one
   */
  private void attachToTransferZone(
      GtfsStop gtfsStop, TransferZone transferZone, boolean reportDisplacedTransferZone) {
    GtfsTransferZoneHelper.attachGtfsStopToTransferZone(gtfsStop, transferZone);

    /* update tracking data. A stop is boarded from a single zone, so mapping it to another leaves the one it held
     * with the stop's identity and modes but without the services calling at it */
    var displacedTransferZone = reportDisplacedTransferZone ? data.getMappedTransferZone(gtfsStop) : null;
    data.registerMappedGtfsStop(gtfsStop, transferZone);
    if(displacedTransferZone != null && !displacedTransferZone.equals(transferZone)){
      registerStopIssue(
          GtfsEntityIssue.STOP_TRANSFER_ZONE_MAPPING_NOT_BOARDED, gtfsStop,
          displacedTransferZone.getIdsAsString(), transferZone.getIdsAsString());
    }
    if(data.getSettings().isLogMappedGtfsZones()) {
      LOGGER.info(String.format("Mapped GTFS stop %s %s at location %s to existing Transfer zone %s %s",
          gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord().toString(),
              transferZone.getXmlId(), transferZone.hasName() ? transferZone.getName() : ""));
    }
  }

  /**
   * Process the GTFS stop which is marked as stop platform and fuse it with the PLANit memory model and previously
   * parsed GTFS entities
   *
   * @param gtfsStop     GTFS stop to processs
   * @param primaryGtfsStopModes identified mode(s) for GTFS stop
   */
  private void handleStopPlatform(final GtfsStop gtfsStop, final List<Mode> primaryGtfsStopModes) {

    var projectedGtfsStopLocation = (Point) PlanitJtsUtils.transformGeometry(
        gtfsStop.getLocationAsPoint(),data.getCrsTransformGtfsToPlanit());

    var nearbyTransferZones = GtfsTransferZoneHelper.findNearbyTransferZones(
        projectedGtfsStopLocation, data.getSettings().getGtfsStopToTransferZoneSearchRadiusMeters(), data);

    TransferZone theTransferZone = null;
    GtfsPlanitEntityOrigin theTransferZoneOrigin = null;
    if(!nearbyTransferZones.isEmpty() &&
        !data.getSettings().isForceCreateNewTransferZoneForGtfsStop(gtfsStop.getStopId())) {

      var existingMatch = findMatchFromExistingTransferZone(gtfsStop, primaryGtfsStopModes, nearbyTransferZones);
      theTransferZone = existingMatch.first();
      theTransferZoneOrigin = existingMatch.second();

    }

    boolean createNewTransferZone = theTransferZone == null;
    boolean matchedWithoutConnectoid = !createNewTransferZone && !data.hasConnectoidForActivatedMode(theTransferZone);
    if(createNewTransferZone || matchedWithoutConnectoid) {
      /* a zone matched without a connectoid gets the connectoids a new zone would get, at the stop */
      var matchedTransferZone = theTransferZone;
      theTransferZone = createStopConnectoidsForTransferZoneOrNewOne(
          gtfsStop, primaryGtfsStopModes, matchedTransferZone, TransferZoneType.PLATFORM);
      if(matchedWithoutConnectoid && theTransferZone != null && data.hasConnectoidForActivatedMode(theTransferZone)) {
        registerStopIssue(
            GtfsEntityIssue.STOP_MATCHED_TRANSFER_ZONE_WITHOUT_CONNECTOID, gtfsStop, theTransferZone.getIdsAsString(),
            theTransferZoneOrigin.getDescription(),
            primaryGtfsStopModes.stream().map(Mode::getName).collect(Collectors.joining(",")));
      }
    }else{
      /* make sure connectoid mode support is updated to secondary modes for the GTFS stop that we matched to
       this transfer zone
      *  needed in case the primary mode of GTFS is not supported by the physical network
       (but the secondary one is) */
      updateTransferZoneConnectoidSecondaryCompatibleModes(
          theTransferZone, ZoneConnectoidType.PT_VEHICLE_STOP, primaryGtfsStopModes);
    }

    if(theTransferZone!= null){

      /* a train or subway stop connected in one direction only gains the other, unless the user nominated its access
       * link */
      if(!data.getSettings().hasOverwrittenGtfsStopToLinkMapping(gtfsStop.getStopId())) {
        for(var primaryMode : primaryGtfsStopModes) {
          if(primaryMode.isTrainOrSubwayMode()) {
            connectInOtherDirection(gtfsStop, theTransferZone, primaryMode);
          }
        }
      }

      if(data.getSettings().isExtendedLoggingForGtfsZoneActivated(gtfsStop.getStopId())){
        String accessLinkIds = "unknown";
        var connectoids = data.getTransferZoneConnectoids(theTransferZone);
        if(connectoids != null){
          final var finalTz = theTransferZone;
          accessLinkIds = connectoids.stream().map(
              c -> c.getAsDirectedAccessZoneEntry(finalTz, ZoneConnectoidType.PT_VEHICLE_STOP)).map(
              e ->
                  "[" + e.getAccessLinkSegments().stream().map(ls -> "(" +
                      ls.getParent().getIdsAsString() + ")").distinct()).collect(Collectors.joining(","));
        }
        String message = createNewTransferZone ?  "triggered creation of new transfer zone" : "matched to existing " +
            "transfer zone";
        LOGGER.info(String.format("[TRACK] GTFS stop %s %s (location %s) %s %s with access link(s): %s",
                gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord(), message,
            theTransferZone.getIdsAsString(),accessLinkIds));
      }

      attachToTransferZone(gtfsStop, theTransferZone);
      if(!createNewTransferZone){
        data.getProfiler().registerMatchedTransferZone(theTransferZoneOrigin);
      }
    }else if(data.getDiagnostics().getDiscardIssue(GtfsObjectType.STOP, gtfsStop.getStopId()) == null){
      /* why the stop has no zone is recorded where it arose and stands as its discard, so restating the outcome
       * here would count the same stop as lost twice and displace the reason with the consequence */
      registerStopIssue(GtfsEntityIssue.STOP_WITHOUT_TRANSFER_ZONE, gtfsStop);
    }

    if(theTransferZone == null && !nearbyTransferZones.isEmpty()){
      registerStopIssue(
          GtfsEntityIssue.STOP_NEARBY_TRANSFER_ZONE_UNUSABLE, gtfsStop,
              nearbyTransferZones.size(),
              nearbyTransferZones.stream().map( tz -> "[(" + tz.getIdsAsString() + "), name: " +
                  (tz.hasName() ? tz.getName() : "n/a") + "]").collect(Collectors.joining(",")));
    }

  }

  /**
   * Process manually overwritten mapping between GTFS stop and existing PLANit transfer zone
   *
   * @param gtfsStop      to process
   * @param primaryGtfsStopModes the primary modes supported by this GTFS stop
   */
  private void handleOverwrittenTransferZoneMapping(GtfsStop gtfsStop, List<Mode> primaryGtfsStopModes) {
    var transferZoneIdAndTypePairs = data.getSettings().getOverwrittenGtfsStopTransferZoneMapping(gtfsStop.getStopId());
    var attachedTransferZones = new LinkedHashSet<TransferZone>();
    for(var transferZoneIdAndTypePair : transferZoneIdAndTypePairs) {
      TransferZone transferZone = null;
      final var transferZoneId = transferZoneIdAndTypePair.first();
      final var idType = transferZoneIdAndTypePair.second();
      if (idType == IdMapperType.EXTERNAL_ID) {
        transferZone = data.getPreExistingTransferZonesByExternalId().get(transferZoneId);
      } else if (idType == IdMapperType.ID) {
        /* the settings refuse an ID that is not a whole number */
        transferZone = data.getZoning().getTransferZones().get(Long.parseLong(transferZoneId));
      } else if (idType == IdMapperType.XML) {
        transferZone = data.getZoning().getTransferZones().getByXmlId(transferZoneId);
      }

      if (transferZone == null) {
        registerStopIssue(
          GtfsEntityIssue.STOP_OVERWRITTEN_TRANSFER_ZONE_NOT_FOUND, gtfsStop, transferZoneId, idType,
            data.getSettings().getOverwrittenGtfsStopTransferZoneMappingReasonOrUnknown(gtfsStop.getStopId(), idType));
        continue;
      }

      if(data.getSettings().isExtendedLoggingForGtfsZoneActivated(gtfsStop.getStopId())){
        LOGGER.info(String.format("[TRACK] GTFS stop %s %s (location %s) manually attached to " +
                        "existing transfer zone %s",
                gtfsStop.getStopId(), gtfsStop.getStopName(), gtfsStop.getLocationAsCoord(),
                transferZone.getIdsAsString()));
      }

      updateTransferZoneConnectoidSecondaryCompatibleModes(
          transferZone, ZoneConnectoidType.PT_VEHICLE_STOP, primaryGtfsStopModes);
      /* which of the zones the settings name is the one boarded from is settled once they have all been applied */
      attachToTransferZone(gtfsStop, transferZone, false);
      attachedTransferZones.add(transferZone);
      registerStopIssue(
          GtfsEntityIssue.STOP_TRANSFER_ZONE_MAPPING_OVERWRITTEN, gtfsStop, transferZone.getIdsAsString());
    }

    if(attachedTransferZones.isEmpty()) {
      return;
    }

    /* settings may pin a stop to more than one transfer zone, which is a single stop having found its zones rather
     * than as many stops as it was given zones */
    data.getProfiler().registerTransferZoneMappedBySettings();

    /* the stop is boarded from a single zone however many it is pinned to, so the others carry its identity and
     * modes without ever being reached by the services calling at it */
    var boardedTransferZone = data.getMappedTransferZone(gtfsStop);
    attachedTransferZones.stream().filter(
        transferZone -> !transferZone.equals(boardedTransferZone)).forEach(
        transferZone -> registerStopIssue(
            GtfsEntityIssue.STOP_TRANSFER_ZONE_MAPPING_NOT_BOARDED, gtfsStop,
            transferZone.getIdsAsString(), boardedTransferZone.getIdsAsString()));
  }

  /**
   * Register an issue against a GTFS stop, counted within the stop's location type.
   * <p>
   * A stop is seen under its location type, so an issue not counted the same way would leave the two sides unable to
   * reconcile: each location type would report everything seen as parsed, while every discard fell outside them.
   * Registering through here keeps the location type on both sides
   * </p>
   *
   * @param issue to register
   * @param gtfsStop the issue concerns
   * @param issueArgs the issue's own arguments, if any
   */
  private void registerStopIssue(
      final GtfsEntityIssue issue, final GtfsStop gtfsStop, final Object... issueArgs) {
    /* where the stop stands is recorded against its id the moment it is read and settled further as each respect is
     * applied, so it is looked up rather than restated here. Restating it left an issue carrying a standing the stop
     * had already moved past */
    data.getDiagnostics().registerIssue(
        issue, gtfsStop.getLocationType(), gtfsStop.getStopId(), createIssueArgs(gtfsStop, issueArgs));
  }

  /**
   * Determine where a GTFS stop sits relative to the area the run covers. A stop is a point, so it is either within
   * reach or it is not, never partly so.
   * <p>
   * Uses the same check that decides whether the stop is discarded for falling outside that area, so what is reported
   * as beyond the area and what is dropped for being beyond it cannot diverge
   * </p>
   *
   * @param gtfsStop to determine scope for
   * @return scope of the stop
   */
  private GtfsEntityScope determineScope(GtfsStop gtfsStop) {
    var stopLocation = gtfsStop.getLocationAsPoint();
    if(stopLocation == null){
      /* without a location there is nothing to place, so it cannot be ruled beyond the area */
      return GtfsEntityScope.IN;
    }
    return data.getBoundingAreaHelper().isPartlyOrWhollyWithinBoundaryArea(stopLocation, true)
        ? GtfsEntityScope.IN : GtfsEntityScope.OUT;
  }

  /**
   * Register the discard of a GTFS stop that lies beyond the area the run covers, distinguishing one that only just
   * falls outside it from one belonging to another region altogether
   *
   * @param gtfsStop to register the discard for
   */
  private void registerOutOfBoundingAreaDiscard(GtfsStop gtfsStop) {
    double distanceToBoundaryMeters = data.getBoundingAreaHelper().calculateProjectedDistanceToBoundingPolygon(
        gtfsStop.getLocationAsPoint(), true);
    data.getDiagnostics().registerIssue(
        distanceToBoundaryMeters <= MAX_DISTANCE_TO_BOUNDING_AREA_TO_REPORT_METERS
            ? GtfsEntityIssue.STOP_JUST_OUTSIDE_BOUNDING_AREA
            : GtfsEntityIssue.STOP_OUTSIDE_BOUNDING_AREA,
        gtfsStop.getLocationType(), gtfsStop.getStopId(),
        createIssueArgs(gtfsStop, String.format("%.2f", distanceToBoundaryMeters)));
  }

  /**
   * Constructor
   *
   * @param data all handler related data is provided, tracked via this instance
   */
  public GtfsPlanitFileHandlerStops(GtfsZoningHandlerData data) {
    super();
    this.data = data;

  }

  /**
   * Handle a GTFS stop
   */
  @Override
  public void handle(GtfsStop gtfsStop) {
    var diagnostics = data.getDiagnostics();

    /* SCOPE: established before anything else, so that a stop beyond the area the run covers is accounted for as
     * such rather than under whichever other check it would have failed first. It is discarded either way. What the
     * stop is and where it sits are both known here, so it is counted once, already settled */
    if(gtfsStop.getLocationType() == null){
      /* what the stop is cannot be established, which is recorded here rather than each time the value is read */
      diagnostics.registerIssue(GtfsEntityIssue.STOP_LOCATION_TYPE_UNREADABLE, gtfsStop.getStopId());
    }

    var scope = determineScope(gtfsStop);
    boolean excludedBySettings = this.data.getSettings().isExcludedGtfsStop(gtfsStop.getStopId());

    /* both respects a stop stands in at this point are answered here, so it is counted once already settled in both,
     * which spares indexing every stop of the feed individually merely to move it between them afterwards */
    diagnostics.registerSeen(
        GtfsObjectType.STOP, gtfsStop.getLocationType(),
        GtfsScopeState.unsettledFor(GtfsObjectType.STOP)
            .with(GtfsScopeDimension.SPATIAL, scope)
            .with(GtfsScopeDimension.SELECTION,
                excludedBySettings ? GtfsEntityScope.OUT : GtfsEntityScope.IN),
        gtfsStop.getStopId());

    if(scope == GtfsEntityScope.OUT){
      registerOutOfBoundingAreaDiscard(gtfsStop);
      return;
    }

    if(excludedBySettings){
      diagnostics.registerIssue(
          GtfsEntityIssue.STOP_EXCLUDED_BY_SETTINGS, gtfsStop.getLocationType(), gtfsStop.getStopId(),
          createIssueArgs(gtfsStop));
      return;
    }

    /* GTFS mode compatibility */
    final List<Mode> gtfsStopModes = data.getSupportedPtModes(gtfsStop);
    if(gtfsStopModes == null){
      /* MODAL SCOPE: no service reaching the stop is no less an answer in this respect than a service of a mode the
       * run does not cover, so it settles here rather than leaving the stop standing in no respect at all */
      diagnostics.registerSeenOutOfScope(
          GtfsObjectType.STOP, GtfsScopeDimension.MODAL, gtfsStop.getLocationType(), gtfsStop.getStopId());
      registerStopIssue(
          GtfsEntityIssue.STOP_NOT_SERVED_BY_ANY_PARSED_SERVICE, gtfsStop);
      return;
    }

    /* MODAL SCOPE: the modes a stop serves are its own, and settle here once they are weighed against those the run
     * covers. The subtype is stated rather than looked up, a stop not carrying one against its id */
    final var activatedModes = data.getActivatedPlanitModes();
    gtfsStopModes.removeIf(m -> !activatedModes.contains(m));
    if(gtfsStopModes.isEmpty()){
      diagnostics.registerSeenOutOfScope(
          GtfsObjectType.STOP, GtfsScopeDimension.MODAL, gtfsStop.getLocationType(), gtfsStop.getStopId());
      registerStopIssue(
          GtfsEntityIssue.STOP_MODE_NOT_ACTIVATED, gtfsStop);
      return;
    }
    diagnostics.registerSeenWithinScope(
        GtfsObjectType.STOP, GtfsScopeDimension.MODAL, gtfsStop.getLocationType(), gtfsStop.getStopId());

    /* OVERRIDES CHECKING */
    {
      if(data.getSettings().isOverwrittenGtfsStopTransferZoneMapping(gtfsStop.getStopId())){
        handleOverwrittenTransferZoneMapping(gtfsStop, gtfsStopModes);
        return;
      }

      if(data.getSettings().isOverwrittenGtfsStopLocation(gtfsStop.getStopId())){
        gtfsStop.setLocationAsCoord(data.getSettings().getOverwrittenGtfsStopLocation(gtfsStop.getStopId()));
      }
    }

    /* processing */
    switch (gtfsStop.getLocationType()){
      case STOP_PLATFORM:
        handleStopPlatform(gtfsStop, gtfsStopModes);
        return;
      case BOARDING_AREA:
        // not processed yet, if we find that boarding areas are used without a platform,
        // they could be treated as a platform
        registerStopIssue(
          GtfsEntityIssue.STOP_UNSUPPORTED_LOCATION_TYPE, gtfsStop, gtfsStop.getLocationType());
        return;
      case STATION:
        // not processed yet
        registerStopIssue(
          GtfsEntityIssue.STOP_UNSUPPORTED_LOCATION_TYPE, gtfsStop, gtfsStop.getLocationType());
        return;
      case GENERIC_NODE:
        // not processed yet
        registerStopIssue(
          GtfsEntityIssue.STOP_UNSUPPORTED_LOCATION_TYPE, gtfsStop, gtfsStop.getLocationType());
        return;
      case ENTRANCE_EXIT:
        // not processed yet, in future these could be used to connect to a separate pedestrian
        // layer but this is not yet available
        registerStopIssue(
          GtfsEntityIssue.STOP_UNSUPPORTED_LOCATION_TYPE, gtfsStop, gtfsStop.getLocationType());
        return;
      default:
        throw new PlanItRunTimeException("Unrecognised GTFS stop location type %s encountered",
                gtfsStop.getLocationType());
    }
  }

}

