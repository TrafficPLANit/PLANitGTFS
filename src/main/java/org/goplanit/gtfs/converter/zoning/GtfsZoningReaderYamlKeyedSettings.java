package org.goplanit.gtfs.converter.zoning;

import org.goplanit.converter.zoning.AccessEgressInjectionSettings;
import org.goplanit.converter.zoning.ZoningConverterUtils;
import org.goplanit.gtfs.converter.GtfsReaderSettings;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.containers.MapUtils;
import org.goplanit.utils.exceptions.ExceptionUtils;
import org.goplanit.utils.id.IdMapperType;
import org.goplanit.utils.misc.LoggingUtils;
import org.goplanit.utils.settings.UserOverride;
import org.goplanit.utils.settings.annotations.SettingsKeyEffect;
import org.goplanit.utils.settings.annotations.SettingsKeyLevel;
import org.goplanit.utils.settings.annotations.SettingsRead;
import org.goplanit.utils.settings.annotations.SettingsSection;
import org.goplanit.utils.settings.annotations.SettingsWrite;
import org.locationtech.jts.geom.Coordinate;

import java.net.URL;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * The keys of the zoning section of a GTFS settings file, of reading the stops as transfer zones: only the methods of
 * its keys and section, each write with the read of the same key. {@link GtfsZoningReaderSettings} extends it with what
 * code needs on top.
 * <p>
 * They say how GTFS stops are matched to transfer zones and placed on the network, and hold the corrections by GTFS
 * stop id a feed needs, each with an optional reason, as the OSM corrections do: stops not read, the transfer zones a
 * stop is matched to, the link it is placed on, its location, stops kept apart and stops given a transfer zone of their
 * own.
 * The keys every GTFS reader shares are at the top level, on the class this one extends
 * </p>
 *
 * @author markr
 */
public abstract class GtfsZoningReaderYamlKeyedSettings extends GtfsReaderSettings {

  /** logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsZoningReaderYamlKeyedSettings.class.getCanonicalName());

  /**
   * Refuse an entry of a correction by GTFS stop id that gives no stop id
   *
   * @param gtfsStopId to check
   * @throws IllegalArgumentException when it is null
   */
  private static void throwIfNoStopId(Object gtfsStopId) {
    ExceptionUtils.throwIllegalArgumentIf(gtfsStopId == null, "No GTFS stop id given");
  }

  /** search radius used when matching GTFS stops to existing transfer zones */
  private double gtfsStopToTransferZoneSearchRadiusMeters = DEFAULT_GTFSSTOP_TRANSFERZONE_SEARCH_METERS;

  /** search radius used when placing GTFS stops on the network */
  private double gtfsStopToLinkSearchRadiusMeters = DEFAULT_GTFSSTOP_LINK_SEARCH_METERS;

  /** when placing a GTFS stop, an end node within this distance of its ideal stop point is reused rather than breaking
   * the link */
  private double maxEndNodeToIdealStopPointMeters =
      ZoningConverterUtils.DEFAULT_MAX_END_NODE_TO_IDEAL_STOP_POINT_METERS;

  /** when breaking a link for a GTFS stop, an inner shape point within this distance of its ideal stop point is used
   * rather than breaking the link right next to it */
  private double maxShapePointToIdealStopPointMeters =
      ZoningConverterUtils.DEFAULT_MAX_SHAPE_POINT_TO_IDEAL_STOP_POINT_METERS;

  /** whether transfer zones no service stops at are removed once the services are read */
  private boolean removeUnusedTransferZones = DEFAULT_REMOVE_UNUSED_TRANSFER_ZONES;

  /** whether each GTFS stop matched to an existing transfer zone is logged */
  private boolean logMappedGtfsZones = DEFAULT_LOG_MAPPED_GTFS_ZONES;

  /** whether each transfer zone made for a GTFS stop is logged */
  private boolean logCreatedGtfsZones = DEFAULT_LOG_CREATED_GTFS_ZONES;

  /** see {@link #getAccessEgressInjectionSettings()} */
  private AccessEgressInjectionSettings accessEgressInjectionSettings = new AccessEgressInjectionSettings();

  /** the GTFS stops not read, by stop id, with their reasons */
  private final SortedMap<String, UserOverride<String>> gtfsStopsExcludedFromParsing = new TreeMap<>();

  /** the transfer zones each GTFS stop is matched to, by stop id, under the kind of id given for them */
  private final SortedMap<IdMapperType, SortedMap<String, UserOverride<List<String>>>>
      transferZonesOfGtfsStopOverrides = new TreeMap<>();

  /** the link each GTFS stop is placed on, by stop id, under the kind of id given for it */
  private final SortedMap<IdMapperType, SortedMap<String, UserOverride<String>>> linkOfGtfsStopOverrides =
      new TreeMap<>();

  /** the location of GTFS stops, by stop id */
  private final SortedMap<String, UserOverride<Coordinate>> locationOfGtfsStopOverrides = new TreeMap<>();

  /** the GTFS stops never matched to a transfer zone together with another GTFS stop, by stop id */
  private final SortedMap<String, UserOverride<String>> gtfsStopsWithoutJointTransferZoneMapping = new TreeMap<>();

  /** the GTFS stops always given a transfer zone of their own, by stop id */
  private final SortedMap<String, UserOverride<String>> gtfsStopsWithNewTransferZone = new TreeMap<>();

  /** the GTFS stops whose link is logged, by stop id */
  private final SortedSet<String> logGtfsStopToLinkMapping = new TreeSet<>();

  /** the GTFS stops whose matching to a transfer zone is logged step by step, by stop id */
  private final SortedSet<String> extendedLoggingForGtfsStops = new TreeSet<>();

  /**
   * Constructor of settings sharing nothing, as settings made from a file of their own are
   *
   * @param inputSource to use, null when not known yet
   * @param countryName of the feed
   * @param routeTypeChoice which route types are mapped to PLANit modes
   */
  protected GtfsZoningReaderYamlKeyedSettings(URL inputSource, String countryName, RouteTypeChoice routeTypeChoice) {
    super(inputSource, countryName, routeTypeChoice);
  }

  /**
   * Constructor sharing the route type choice, the mapping and the route types read of other settings, so changing the
   * route types of either changes both, with their input source and country
   *
   * @param other to share the route types of, such as the services settings the stops are read with
   */
  protected GtfsZoningReaderYamlKeyedSettings(GtfsReaderSettings other) {
    super(other);
  }

  /** default flag setting whether to remove unused transfer zones after GTFS parsing is complete */
  public static final boolean DEFAULT_REMOVE_UNUSED_TRANSFER_ZONES = true;

  /** default search radius for mapping GTFS stops to PLANit transfer zones */
  public static final double DEFAULT_GTFSSTOP_TRANSFERZONE_SEARCH_METERS = 40.0;

  /** default search radius for mapping GTFS stops to PLANit links for determining stop locations on road/rail/water */
  public static final double DEFAULT_GTFSSTOP_LINK_SEARCH_METERS = 40.0;

  /** default setting for logging mappings between GTFS zones and existing PLANit transfer zones */
  public static final boolean DEFAULT_LOG_MAPPED_GTFS_ZONES = false;

  /** default setting for logging the creation of new transfer zones based and GTFS stops */
  public static final boolean DEFAULT_LOG_CREATED_GTFS_ZONES = false;

  /**
   * The default buffer distance when looking for links within a distance of the closest link to a GTFS stop
   * to create connectoids (stop_locations).
   * In case candidates are so close just selecting the closest can lead to problems. By identifying multiple
   * candidates via this buffer, we can then use more sophisticated ways than proximity
   * to determine the best candidate
   */
  public static final double DEFAULT_CLOSEST_LINK_SEARCH_BUFFER_DISTANCE_M = 8;

  /**
   * Search radius in meters to map a GTFS stop location to an existing PLANit transfer zone
   *
   * @return searchRadiusMeters being applied
   */
  @SettingsRead(key = "gtfsStopToTransferZoneSearchRadiusMeters")
  public double getGtfsStopToTransferZoneSearchRadiusMeters() {
    return this.gtfsStopToTransferZoneSearchRadiusMeters;
  }

  /**
   * Search radius in meters to map a GTFS stop location to an existing PLANit transfer zone
   *
   * @param searchRadiusMeters to apply
   */
  @SettingsWrite(key = "gtfsStopToTransferZoneSearchRadiusMeters", level = SettingsKeyLevel.UNCOMMON,
      description = "Furthest an existing transfer zone may be from a GTFS stop to be matched to it, in metres")
  public void setGtfsStopToTransferZoneSearchRadiusMeters(Number searchRadiusMeters) {
    this.gtfsStopToTransferZoneSearchRadiusMeters = searchRadiusMeters.doubleValue();
  }

  /**
   * Search radius in meters to map a GTFS stop location to an existing PLANit link (for its stop location)
   *
   * @return searchRadiusMeters being applied
   */
  @SettingsRead(key = "gtfsStopToLinkSearchRadiusMeters")
  public double getGtfsStopToLinkSearchRadiusMeters() {
    return this.gtfsStopToLinkSearchRadiusMeters;
  }

  /**
   * Search radius in meters to map a GTFS stop location to an existing PLANit link (for its stop location)
   *
   * @param searchRadiusMeters to apply
   */
  @SettingsWrite(key = "gtfsStopToLinkSearchRadiusMeters", level = SettingsKeyLevel.UNCOMMON,
      description = "Furthest a link may be from a GTFS stop to be the link the stop is placed on, in metres")
  public void setGtfsStopToLinkSearchRadiusMeters(Number searchRadiusMeters) {
    this.gtfsStopToLinkSearchRadiusMeters = searchRadiusMeters.doubleValue();
  }

  /**
   * Distance within which an end node of the link chosen for a new GTFS stop is reused rather than breaking the link,
   * measured from the stop's ideal stop point: the point of the link closest to the GTFS stop
   *
   * @return distance in meters
   */
  @SettingsRead(key = "maxEndNodeToIdealStopPointMeters")
  public double getMaxEndNodeToIdealStopPointMeters() {
    return this.maxEndNodeToIdealStopPointMeters;
  }

  /**
   * Set the distance within which an end node of the link chosen for a new GTFS stop is reused rather than breaking
   * the link, measured from the stop's ideal stop point
   *
   * @param maxEndNodeToIdealStopPointMeters to apply
   */
  @SettingsWrite(key = "maxEndNodeToIdealStopPointMeters", level = SettingsKeyLevel.UNCOMMON,
      description = "Distance from its ideal stop point within which an end node of the link chosen for a GTFS stop " +
          "is used, rather than breaking the link, in metres")
  public void setMaxEndNodeToIdealStopPointMeters(Number maxEndNodeToIdealStopPointMeters) {
    this.maxEndNodeToIdealStopPointMeters = maxEndNodeToIdealStopPointMeters.doubleValue();
  }

  /**
   * Distance within which an inner shape point of the link chosen for a new GTFS stop is used to break the link at,
   * rather than breaking it right next to it, measured from the stop's ideal stop point
   *
   * @return distance in meters
   */
  @SettingsRead(key = "maxShapePointToIdealStopPointMeters")
  public double getMaxShapePointToIdealStopPointMeters() {
    return this.maxShapePointToIdealStopPointMeters;
  }

  /**
   * Set the distance within which an inner shape point of the link chosen for a new GTFS stop is used to break the
   * link at, measured from the stop's ideal stop point
   *
   * @param maxShapePointToIdealStopPointMeters to apply
   */
  @SettingsWrite(key = "maxShapePointToIdealStopPointMeters", level = SettingsKeyLevel.UNCOMMON,
      description = "Distance from its ideal stop point within which a shape point of the link chosen for a GTFS " +
          "stop is used to break the link, in metres")
  public void setMaxShapePointToIdealStopPointMeters(Number maxShapePointToIdealStopPointMeters) {
    this.maxShapePointToIdealStopPointMeters = maxShapePointToIdealStopPointMeters.doubleValue();
  }

  /**
   * Whether to remove the transfer zones no service stops at once the services are read
   *
   * @return true when removing unused transfer zones, false otherwise
   */
  @SettingsRead(key = "removeUnusedTransferZones")
  public boolean isRemoveUnusedTransferZones() {
    return removeUnusedTransferZones;
  }

  /**
   * Set whether to remove the transfer zones no service stops at once the services are read
   *
   * @param removeUnusedTransferZones when true, remove unused transfer zones, otherwise do not
   */
  @SettingsWrite(key = "removeUnusedTransferZones", level = SettingsKeyLevel.COMMON,
      description = "Remove the transfer zones no service stops at once the services are read")
  public void setRemoveUnusedTransferZones(boolean removeUnusedTransferZones) {
    this.removeUnusedTransferZones = removeUnusedTransferZones;
  }

  /**
   * Whether to log each GTFS stop matched to an existing transfer zone
   *
   * @return true when mapped GTFS stops logged, false otherwise
   */
  @SettingsRead(key = "logMappedGtfsZones")
  public boolean isLogMappedGtfsZones() {
    return logMappedGtfsZones;
  }

  /**
   * Set whether to log each GTFS stop matched to an existing transfer zone
   *
   * @param logMappedGtfsZones when true mapped GTFS stops are logged, otherwise not
   */
  @SettingsWrite(key = "logMappedGtfsZones", level = SettingsKeyLevel.RARE,
      description = "Log each GTFS stop matched to an existing transfer zone")
  public void setLogMappedGtfsZones(boolean logMappedGtfsZones) {
    this.logMappedGtfsZones = logMappedGtfsZones;
  }

  /**
   * Whether to log each transfer zone made for a GTFS stop
   *
   * @return true when newly created transfer zones based on GTFS stops logged, false otherwise
   */
  @SettingsRead(key = "logCreatedGtfsZones")
  public boolean isLogCreatedGtfsZones() {
    return logCreatedGtfsZones;
  }

  /**
   * Set whether to log each transfer zone made for a GTFS stop
   *
   * @param logCreatedGtfsZones when true, each newly created (unmapped) transfer zones based on GTFS stops are
   *                            logged, otherwise not
   */
  @SettingsWrite(key = "logCreatedGtfsZones", level = SettingsKeyLevel.RARE,
      description = "Log each transfer zone made for a GTFS stop")
  public void setLogCreatedGtfsZones(boolean logCreatedGtfsZones) {
    this.logCreatedGtfsZones = logCreatedGtfsZones;
  }

  /**
   * The settings of connecting the stops to the network for access and egress, each at its default until changed
   *
   * @return the settings, to change in place
   */
  @SettingsSection(key = "accessEgressInjection", level = SettingsKeyLevel.UNCOMMON, description =
      "Linking stops to the nearby network so passengers can reach them, such as ferry stops to the land network")
  public AccessEgressInjectionSettings getAccessEgressInjectionSettings() {
    return accessEgressInjectionSettings;
  }

  /**
   * Every GTFS stop not read, with its reason, see {@link #excludeGtfsStopFromParsing(UserOverride)}
   *
   * @return the stops by stop id, in order, unmodifiable, empty when none
   */
  @SettingsRead(key = "gtfsStopsExcludedFromParsing")
  public Map<String, UserOverride<String>> getGtfsStopsExcludedFromParsing() {
    return Collections.unmodifiableMap(gtfsStopsExcludedFromParsing);
  }

  /**
   * Do not read a GTFS stop, such as one whose warnings are known not to matter; excluding it again replaces the reason
   * given before
   *
   * @param gtfsStopId of the stop, with the reason when there is one
   * @throws IllegalArgumentException storing nothing, when no stop id is given
   */
  @SettingsWrite(key = "gtfsStopsExcludedFromParsing", effect = SettingsKeyEffect.ADD_EACH,
      level = SettingsKeyLevel.UNCOMMON, description = "GTFS stops not read, by id, each with an optional reason")
  public void excludeGtfsStopFromParsing(UserOverride<String> gtfsStopId) {
    throwIfNoStopId(gtfsStopId == null ? null : gtfsStopId.getValue());
    gtfsStopsExcludedFromParsing.put(gtfsStopId.getValue(), gtfsStopId);
  }

  /**
   * Every set of transfer zones GTFS stops are matched to, with its reason, see
   * {@link #overrideTransferZonesOfGtfsStops(IdMapperType, Map)}
   *
   * @return the ids of the transfer zones by stop id, in order, under the kind of id given for them, only the kinds
   *     with an entry, unmodifiable at both levels, empty when none
   */
  @SettingsRead(key = "transferZonesOfGtfsStopOverrides")
  public Map<IdMapperType, Map<String, UserOverride<List<String>>>> getTransferZonesOfGtfsStopOverrides() {
    return MapUtils.unmodifiableMapOfMaps(transferZonesOfGtfsStopOverrides);
  }

  /**
   * Match GTFS stops to existing transfer zones, such as platforms, where the matching would pick a wrong one or none.
   * A stop may be matched to several transfer zones, as a GTFS stop may stand for platforms the zoning holds apart. A
   * stop given again under the same kind of id keeps only the transfer zones given last
   *
   * @param transferZoneIdType the kind of id given for the transfer zones: XML, EXTERNAL_ID or ID
   * @param transferZoneIdsByGtfsStopId the ids of the transfer zones of each stop, with the reason when there is one,
   *     by stop id
   * @throws IllegalArgumentException storing nothing, when the kind of id or a stop id is not given, or a stop is given
   *     no transfer zone or a transfer zone without an id, or an ID that is not a whole number
   */
  @SettingsWrite(key = "transferZonesOfGtfsStopOverrides", effect = SettingsKeyEffect.PUT_EACH,
      level = SettingsKeyLevel.UNCOMMON, description = "The transfer zones each GTFS stop is matched to, by stop id, " +
      "under the kind of id given for the transfer zones: XML, EXTERNAL_ID or ID")
  public void overrideTransferZonesOfGtfsStops(
      IdMapperType transferZoneIdType, Map<String, UserOverride<List<String>>> transferZoneIdsByGtfsStopId) {
    ExceptionUtils.throwIllegalArgumentIf(transferZoneIdType == null, "No kind of transfer zone id given");
    transferZoneIdsByGtfsStopId.forEach((gtfsStopId, transferZoneIds) -> {
      throwIfNoStopId(gtfsStopId);
      ExceptionUtils.throwIllegalArgumentIf(transferZoneIds == null || transferZoneIds.getValue() == null ||
              transferZoneIds.getValue().isEmpty() || transferZoneIds.getValue().stream().anyMatch(Objects::isNull),
          "GTFS stop %s is given no transfer zone", gtfsStopId);
      transferZoneIds.getValue().forEach(transferZoneId -> ExceptionUtils.throwIllegalArgumentIf(
          transferZoneIdType == IdMapperType.ID && !transferZoneId.matches("\\d{1,18}"),
          "Transfer zone id %s of GTFS stop %s is not a whole number, as an ID is", transferZoneId, gtfsStopId));
    });
    transferZonesOfGtfsStopOverrides.computeIfAbsent(transferZoneIdType, type -> new TreeMap<>())
        .putAll(transferZoneIdsByGtfsStopId);
  }

  /**
   * Every link GTFS stops are placed on, with its reason, see {@link #overrideLinkOfGtfsStops(IdMapperType, Map)}
   *
   * @return the link id by stop id, in order, under the kind of id given for it, only the kinds with an entry,
   *     unmodifiable at both levels, empty when none
   */
  @SettingsRead(key = "linkOfGtfsStopOverrides")
  public Map<IdMapperType, Map<String, UserOverride<String>>> getLinkOfGtfsStopOverrides() {
    return MapUtils.unmodifiableMapOfMaps(linkOfGtfsStopOverrides);
  }

  /**
   * Place GTFS stops on links, where the placing would pick a wrong one or none; only for stops not matched to an
   * existing transfer zone, whose placing is known already. A stop has one link, so a stop given before, under any kind
   * of id, keeps only the link given here
   *
   * @param linkIdType the kind of id given for the links: XML, EXTERNAL_ID or ID
   * @param linkIdByGtfsStopId the link id of each stop, with the reason when there is one, by stop id
   * @throws IllegalArgumentException storing nothing, when the kind of id, a stop id or a link id is not given
   */
  @SettingsWrite(key = "linkOfGtfsStopOverrides", effect = SettingsKeyEffect.PUT_EACH,
      level = SettingsKeyLevel.UNCOMMON, description = "The link each GTFS stop is placed on, by stop id, under the " +
      "kind of id given for the link: XML, EXTERNAL_ID or ID")
  public void overrideLinkOfGtfsStops(IdMapperType linkIdType, Map<String, UserOverride<String>> linkIdByGtfsStopId) {
    ExceptionUtils.throwIllegalArgumentIf(linkIdType == null, "No kind of link id given");
    linkIdByGtfsStopId.forEach((gtfsStopId, linkId) -> {
      throwIfNoStopId(gtfsStopId);
      ExceptionUtils.throwIllegalArgumentIf(
          linkId == null || linkId.getValue() == null, "GTFS stop %s is given no link", gtfsStopId);
    });

    /* a stop has one link, so one given under another kind of id before is dropped */
    linkOfGtfsStopOverrides.values().forEach(linkIds -> linkIds.keySet().removeAll(linkIdByGtfsStopId.keySet()));
    linkOfGtfsStopOverrides.values().removeIf(Map::isEmpty);
    linkOfGtfsStopOverrides.computeIfAbsent(linkIdType, type -> new TreeMap<>()).putAll(linkIdByGtfsStopId);
  }

  /**
   * Every location of a GTFS stop given, with its reason, see {@link #overrideLocationOfGtfsStop(String, UserOverride)}
   *
   * @return the locations by stop id, in order, unmodifiable, empty when none
   */
  @SettingsRead(key = "locationOfGtfsStopOverrides")
  public Map<String, UserOverride<Coordinate>> getLocationOfGtfsStopOverrides() {
    return Collections.unmodifiableMap(locationOfGtfsStopOverrides);
  }

  /**
   * Read a GTFS stop at another location than the feed's, such as one slightly off the road it serves; giving it again
   * replaces the location given before
   *
   * @param gtfsStopId of the stop
   * @param location in degrees, the longitude its x and the latitude its y, with the reason when there is one
   * @throws IllegalArgumentException storing nothing, when no stop id or location is given
   */
  @SettingsWrite(key = "locationOfGtfsStopOverrides", effect = SettingsKeyEffect.PUT_EACH,
      level = SettingsKeyLevel.UNCOMMON,
      description = "The location of GTFS stops, by stop id, by their latitude and longitude in degrees")
  public void overrideLocationOfGtfsStop(String gtfsStopId, UserOverride<Coordinate> location) {
    throwIfNoStopId(gtfsStopId);
    ExceptionUtils.throwIllegalArgumentIf(location == null || location.getValue() == null,
        "GTFS stop %s is given no location", gtfsStopId);
    locationOfGtfsStopOverrides.put(gtfsStopId, location);
  }

  /**
   * Every GTFS stop never matched to a transfer zone together with another GTFS stop, with its reason, see
   * {@link #disallowGtfsStopToTransferZoneJointMapping(UserOverride)}
   *
   * @return the stops by stop id, in order, unmodifiable, empty when none
   */
  @SettingsRead(key = "gtfsStopsWithoutJointTransferZoneMapping")
  public Map<String, UserOverride<String>> getGtfsStopsWithoutJointTransferZoneMapping() {
    return Collections.unmodifiableMap(gtfsStopsWithoutJointTransferZoneMapping);
  }

  /**
   * Never match a GTFS stop to a transfer zone together with another, nearby, GTFS stop: a transfer zone of its own is
   * made instead; giving it again replaces the reason given before
   *
   * @param gtfsStopId of the stop, with the reason when there is one
   * @throws IllegalArgumentException storing nothing, when no stop id is given
   */
  @SettingsWrite(key = "gtfsStopsWithoutJointTransferZoneMapping", effect = SettingsKeyEffect.ADD_EACH,
      level = SettingsKeyLevel.UNCOMMON, description = "GTFS stops never matched to a transfer zone together with " +
      "another GTFS stop, by id, each with an optional reason")
  public void disallowGtfsStopToTransferZoneJointMapping(UserOverride<String> gtfsStopId) {
    throwIfNoStopId(gtfsStopId == null ? null : gtfsStopId.getValue());
    gtfsStopsWithoutJointTransferZoneMapping.put(gtfsStopId.getValue(), gtfsStopId);
  }

  /**
   * Every GTFS stop always given a transfer zone of its own, with its reason, see
   * {@link #forceCreateNewTransferZoneForGtfsStop(UserOverride)}
   *
   * @return the stops by stop id, in order, unmodifiable, empty when none
   */
  @SettingsRead(key = "gtfsStopsWithNewTransferZone")
  public Map<String, UserOverride<String>> getGtfsStopsWithNewTransferZone() {
    return Collections.unmodifiableMap(gtfsStopsWithNewTransferZone);
  }

  /**
   * Always give a GTFS stop a transfer zone of its own, never matching it to an existing one; giving it again replaces
   * the reason given before
   *
   * @param gtfsStopId of the stop, with the reason when there is one
   * @throws IllegalArgumentException storing nothing, when no stop id is given
   */
  @SettingsWrite(key = "gtfsStopsWithNewTransferZone", effect = SettingsKeyEffect.ADD_EACH,
      level = SettingsKeyLevel.UNCOMMON, description = "GTFS stops always given a transfer zone of their own, never " +
      "matched to an existing one, by id, each with an optional reason")
  public void forceCreateNewTransferZoneForGtfsStop(UserOverride<String> gtfsStopId) {
    throwIfNoStopId(gtfsStopId == null ? null : gtfsStopId.getValue());
    gtfsStopsWithNewTransferZone.put(gtfsStopId.getValue(), gtfsStopId);
  }

  /**
   * The GTFS stops whose link is logged
   *
   * @return the stop ids, in order, unmodifiable
   */
  @SettingsRead(key = "logGtfsStopToLinkMapping")
  public SortedSet<String> getLogGtfsStopToLinkMapping() {
    return Collections.unmodifiableSortedSet(logGtfsStopToLinkMapping);
  }

  /**
   * Log the PLANit link a GTFS stop is placed on, so what was chosen can be checked by hand
   *
   * @param gtfsStopId of the stop
   * @throws IllegalArgumentException storing nothing, when no stop id is given
   */
  @SettingsWrite(key = "logGtfsStopToLinkMapping", effect = SettingsKeyEffect.ADD_EACH, level = SettingsKeyLevel.RARE,
      description = "GTFS stops, by id, whose link is logged")
  public void addLogGtfsStopToLinkMapping(String gtfsStopId) {
    throwIfNoStopId(gtfsStopId);
    logGtfsStopToLinkMapping.add(gtfsStopId);
  }

  /**
   * The GTFS stops whose matching to a transfer zone is logged step by step
   *
   * @return the stop ids, in order, unmodifiable
   */
  @SettingsRead(key = "extendedLoggingForGtfsStops")
  public SortedSet<String> getExtendedLoggingForGtfsStops() {
    return Collections.unmodifiableSortedSet(extendedLoggingForGtfsStops);
  }

  /**
   * Log step by step how a GTFS stop is matched to a transfer zone or given one
   *
   * @param gtfsStopId of the stop
   * @throws IllegalArgumentException storing nothing, when no stop id is given
   */
  @SettingsWrite(key = "extendedLoggingForGtfsStops", effect = SettingsKeyEffect.ADD_EACH,
      level = SettingsKeyLevel.RARE,
      description = "GTFS stops, by id, whose matching to a transfer zone is logged step by step")
  public void activateExtendedLoggingForGtfsZone(String gtfsStopId) {
    throwIfNoStopId(gtfsStopId);
    extendedLoggingForGtfsStops.add(gtfsStopId);
  }

  /**
   * Put back every key of the zoning section at its default and remove every correction, besides what the keys every
   * GTFS reader shares put back
   */
  @Override
  public void reset() {
    super.reset();
    this.gtfsStopToTransferZoneSearchRadiusMeters = DEFAULT_GTFSSTOP_TRANSFERZONE_SEARCH_METERS;
    this.gtfsStopToLinkSearchRadiusMeters = DEFAULT_GTFSSTOP_LINK_SEARCH_METERS;
    this.maxEndNodeToIdealStopPointMeters = ZoningConverterUtils.DEFAULT_MAX_END_NODE_TO_IDEAL_STOP_POINT_METERS;
    this.maxShapePointToIdealStopPointMeters = ZoningConverterUtils.DEFAULT_MAX_SHAPE_POINT_TO_IDEAL_STOP_POINT_METERS;
    this.removeUnusedTransferZones = DEFAULT_REMOVE_UNUSED_TRANSFER_ZONES;
    this.logMappedGtfsZones = DEFAULT_LOG_MAPPED_GTFS_ZONES;
    this.logCreatedGtfsZones = DEFAULT_LOG_CREATED_GTFS_ZONES;
    this.accessEgressInjectionSettings = new AccessEgressInjectionSettings();
    this.gtfsStopsExcludedFromParsing.clear();
    this.transferZonesOfGtfsStopOverrides.clear();
    this.linkOfGtfsStopOverrides.clear();
    this.locationOfGtfsStopOverrides.clear();
    this.gtfsStopsWithoutJointTransferZoneMapping.clear();
    this.gtfsStopsWithNewTransferZone.clear();
    this.logGtfsStopToLinkMapping.clear();
    this.extendedLoggingForGtfsStops.clear();
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void logSettings(int level) {
    super.logSettings(level);
    LOGGER.info(LoggingUtils.settingsValue("Log GTFS stop-transfer mappings", isLogMappedGtfsZones(), level));
    LOGGER.info(LoggingUtils.settingsValue(
        "GTFS stop-transfer search radius (m)",
        String.format("%.1f", getGtfsStopToTransferZoneSearchRadiusMeters()),
        level));
    LOGGER.info(LoggingUtils.settingsValue(
        "GTFS stop-link search radius (m)",
        String.format("%.1f", getGtfsStopToLinkSearchRadiusMeters()),
        level));
    LOGGER.info(LoggingUtils.settingsValue(
        "End node reused within distance of ideal stop point (m)",
        String.format("%.1f", getMaxEndNodeToIdealStopPointMeters()),
        level));
    LOGGER.info(LoggingUtils.settingsValue(
        "Link broken at shape point within distance of ideal stop point (m)",
        String.format("%.1f", getMaxShapePointToIdealStopPointMeters()),
        level));
    LOGGER.info(LoggingUtils.settingsValue("Remove unused transfer zones", isRemoveUnusedTransferZones(), level));
    LOGGER.info(LoggingUtils.settingsSection("Access/egress injection settings", level + 1));
    accessEgressInjectionSettings.logSettings(level + 1);
  }
}
