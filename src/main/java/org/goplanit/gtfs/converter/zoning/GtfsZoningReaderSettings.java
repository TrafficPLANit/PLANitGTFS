package org.goplanit.gtfs.converter.zoning;

import org.goplanit.gtfs.converter.GtfsReaderSettings;
import org.goplanit.gtfs.converter.GtfsReaderSettingsSchema;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.ProblemsRunTimeException;
import org.goplanit.utils.id.IdMapperType;
import org.goplanit.utils.misc.LoggingUtils;
import org.goplanit.utils.misc.Pair;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.settings.SettingsSource;
import org.goplanit.utils.settings.SettingsYamlLoader;
import org.goplanit.utils.settings.UserOverride;
import org.goplanit.utils.settings.annotations.CoveredBySettingsKey;
import org.goplanit.utils.settings.annotations.SettingsKeyLevel;
import org.goplanit.utils.settings.annotations.SettingsSection;
import org.goplanit.utils.settings.annotations.SettingsTopLevelValue;
import org.locationtech.jts.geom.Coordinate;

import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Capture all the user configurable settings regarding how to
 * parse (if at all) (public transport) transfer infrastructure such as stations, poles, platforms, and other
 * stop and transfer related infrastructure captured from raw (static) GTFS feeds
 * <p>
 * Their keys are on {@link GtfsZoningReaderYamlKeyedSettings}, in the zoning section of a GTFS settings file, and the
 * keys every GTFS reader shares at its top level; these settings add what code needs on top: conveniences giving
 * several values at once or a correction from its parts, and the questions the stops handler asks of the settings
 * </p>
 *
 * @author markr
 *
 */
@SettingsSection(key = "zoning", level = SettingsKeyLevel.COMMON, description = "The settings of reading the stops " +
    "as transfer zones: how they are matched and placed, corrections by GTFS stop id, and what is logged")
public class GtfsZoningReaderSettings extends GtfsZoningReaderYamlKeyedSettings {

  /**
   * logger to use
   */
  private static final Logger LOGGER = Logger.getLogger(GtfsZoningReaderSettings.class.getCanonicalName());

  /**
   * The link a GTFS stop is placed on, with the kind of id it is given under; a stop has one at most
   *
   * @param gtfsStopId to find the link of
   * @return the link id with its reason, and the kind of id, null when no link is given for the stop
   */
  private Pair<UserOverride<String>, IdMapperType> findLinkOfGtfsStopOverride(final String gtfsStopId) {
    for (var linkIdsOfType : getLinkOfGtfsStopOverrides().entrySet()) {
      var linkId = linkIdsOfType.getValue().get(gtfsStopId);
      if (linkId != null) {
        return Pair.of(linkId, linkIdsOfType.getKey());
      }
    }
    return null;
  }

  /**
   * Zoning reader settings made from settings files, such as
   * <pre>
   * planitGtfsReaderSettings: 1
   * country: Australia
   * inputSource: sydney.zip
   * zoning:
   *   removeUnusedTransferZones: false
   * </pre>
   * <p>
   * The sources apply in order, a later one winning for a replacing key.
   * </p>
   *
   * @param sources in the order they apply
   * @return the settings
   * @throws ProblemsRunTimeException holding every problem found in the sources
   */
  public static GtfsZoningReaderSettings createFromYaml(List<SettingsSource> sources) {
    return new SettingsYamlLoader(GtfsReaderSettingsSchema.SCHEMA, sources).create(GtfsZoningReaderSettings.class);
  }

  /**
   * Constructor without a country, the extended route types mapped, sharing nothing with other settings, the input
   * source and other settings to be populated afterwards
   */
  public GtfsZoningReaderSettings() {
    this(DEFAULT_ROUTE_TYPE_CHOICE);
  }

  /**
   * Constructor without a country, sharing nothing with other settings, the one settings made from a file of their own
   * are made with
   *
   * @param routeTypeChoice which route types are mapped to PLANit modes
   */
  public GtfsZoningReaderSettings(
      @SettingsTopLevelValue(key = ROUTE_TYPE_CHOICE_KEY, description = ROUTE_TYPE_CHOICE_DESCRIPTION)
      RouteTypeChoice routeTypeChoice) {
    super((URL) null, DEFAULT_COUNTRY_NAME, routeTypeChoice);
  }

  /**
   * Constructor sharing the route type choice, the mode mapping and the route types read of the settings given, so the
   * two stay in step. Useful when both settings are used in conjunction and we want to avoid having to sync information
   *
   * @param settings to share the route types of
   */
  public GtfsZoningReaderSettings(GtfsReaderSettings settings) {
    super(settings);
  }


  /**
   * Provide the mapping from a PLANit service node in the service network to its GTFS STOP ID
   *
   * @return function mapping to perform conversion from a given service node to GTFS STOP ID
   */
  public Function<ServiceNode, String> getServiceNodeToGtfsStopIdFunction() {
    return GtfsServicesReaderSettings.getServiceNodeToGtfsStopIdMapping();
  }

  /**
   * Provide explicit mapping for GTFS stop id to an existing PLANit transfer zone, e.g., platform, pole, station,
   * halt, stop, etc. (by its external id, e.g. OSM id). This overrides the parser's mapping functionality and
   * immediately maps the stop to this entity. Can be useful to avoid warnings or wrong mapping of stop locations in
   * case the automated behaviour does not perform as expected.
   * <p>
   * It also allows one to map a GTFS stop to multiple transfer zones in case the GTFS information is more aggregate
   * than the transfer zones, e.g., if the underlying OSM data has resulted in separate platforms, but the GTFS stop
   * reflects all platforms at once
   * </p>
   *
   * @param gtfsStopId     Id of stop location
   * @param transferZoneId Id of waiting area (platform, pole, etc.), written as text
   * @param idType         which id of the transfer zone (XML which is in the persisted PLANit file, or external
   *                       (likely for example the original OSM id); a reason given before for the stop under this
   *                       kind of id is kept
   */
  @CoveredBySettingsKey("transferZonesOfGtfsStopOverrides")
  public void addOverwriteGtfsStopTransferZoneMapping(
      final String gtfsStopId, final Object transferZoneId, final IdMapperType idType) {
    var transferZoneIds = new ArrayList<String>();
    String reason = null;
    var givenBefore = getTransferZonesOfGtfsStopOverrides().getOrDefault(idType, Map.of()).get(gtfsStopId);
    if (givenBefore != null) {
      transferZoneIds.addAll(givenBefore.getValue());
      reason = givenBefore.getReason();
    }
    transferZoneIds.add(transferZoneId == null ? null : transferZoneId.toString());
    overrideTransferZonesOfGtfsStops(
        idType, Collections.singletonMap(gtfsStopId, UserOverride.of(List.copyOf(transferZoneIds), reason)));
  }

  /**
   * Verify if stop id is marked for overwritten transfer zone mapping
   *
   * @param gtfsStopId to verify
   * @return true when present, false otherwise
   */
  public boolean isOverwrittenGtfsStopTransferZoneMapping(final String gtfsStopId) {
    return getTransferZonesOfGtfsStopOverrides().values().stream()
        .anyMatch(transferZoneIdsByGtfsStopId -> transferZoneIdsByGtfsStopId.containsKey(gtfsStopId));
  }

  /**
   * get explicitly mapped transfer zone(s') ids for given GTFS stop id  (if any))
   *
   * @param gtfsStopId to collect for
   * @return mapped transfer zone id(s) and the kind of id each is, by kind of id (null if none is mapped)
   */
  public List<Pair<String, IdMapperType>> getOverwrittenGtfsStopTransferZoneMapping(final String gtfsStopId) {
    var transferZoneIdsAndTypes = new ArrayList<Pair<String, IdMapperType>>();
    getTransferZonesOfGtfsStopOverrides().forEach((idType, transferZoneIdsByGtfsStopId) -> {
      var transferZoneIds = transferZoneIdsByGtfsStopId.get(gtfsStopId);
      if (transferZoneIds != null) {
        transferZoneIds.getValue().forEach(
            transferZoneId -> transferZoneIdsAndTypes.add(Pair.of(transferZoneId, idType)));
      }
    });
    return transferZoneIdsAndTypes.isEmpty() ? null : transferZoneIdsAndTypes;
  }

  /**
   * The reason the transfer zones of a GTFS stop given under a kind of id were given, for telling the user why a
   * correction that could not be carried out was there
   *
   * @param gtfsStopId to collect for
   * @param idType the kind of id the transfer zones were given under
   * @return the reason, {@link UserOverride#REASON_UNKNOWN} when none was given, null when no transfer zones were given
   */
  public String getOverwrittenGtfsStopTransferZoneMappingReasonOrUnknown(
      final String gtfsStopId, final IdMapperType idType) {
    var transferZoneIds = getTransferZonesOfGtfsStopOverrides().getOrDefault(idType, Map.of()).get(gtfsStopId);
    return transferZoneIds == null ? null : transferZoneIds.getReasonOrUnknown();
  }

  /**
   * Provide explicit mapping for GTFS stop id to an alternative location. USeful in case the original location
   * is slightly off compared
   * to underlying network making finding an automated mapping to the network problematic. Often, moving the
   * location slighty further away from the road
   * will solve this problem.
   *
   * @param gtfsStopId id of stop location
   * @param latitude   new latitude
   * @param longitude  new longitude
   */
  @CoveredBySettingsKey("locationOfGtfsStopOverrides")
  public void setOverwriteGtfsStopLocation(final String gtfsStopId, double latitude, double longitude) {
    overrideLocationOfGtfsStop(gtfsStopId, UserOverride.of(new Coordinate(longitude /*x*/, latitude/*y*/)));
  }

  /**
   * Verify if stop id is marked for overwritten location
   *
   * @param gtfsStopId to verify
   * @return true when present, false otherwise
   */
  public boolean isOverwrittenGtfsStopLocation(final String gtfsStopId) {
    return getLocationOfGtfsStopOverrides().containsKey(gtfsStopId);
  }

  /**
   * get explicitly mapped location for given GTFS stop id  (if any))
   *
   * @param gtfsStopId to collect for
   * @return mapped transfer zone (null if none is mapped)
   */
  public Coordinate getOverwrittenGtfsStopLocation(final String gtfsStopId) {
    return UserOverride.getValueOrNull(getLocationOfGtfsStopOverrides().get(gtfsStopId));
  }

  /** Check if extensive logging on how particular GTFS stop is being parsed is activated
   *
   * @param gtfsStopId to verify
   * @return boolean indication if extended logging is activated or not
   */
  public boolean isExtendedLoggingForGtfsZoneActivated(String gtfsStopId){
    return getExtendedLoggingForGtfsStops().contains(gtfsStopId);
  }

  /** Allow user to trigger extensive logging on how particular GTFS stops are being parsed and converted into a PLANit
   * transfer zone
   *
   * @param gtfsStopIds to activate extended logging for
   */
  @CoveredBySettingsKey("extendedLoggingForGtfsStops")
  public void activateExtendedLoggingForGtfsZones(String... gtfsStopIds){
    activateExtendedLoggingForGtfsZones(Arrays.asList(gtfsStopIds));
  }

  /** Allow user to trigger extensive logging on how particular GTFS stops are being parsed and converted into a PLANit
   * transfer zone
   *
   * @param gtfsStopIds to activate extended logging for
   */
  @CoveredBySettingsKey("extendedLoggingForGtfsStops")
  public void activateExtendedLoggingForGtfsZones(final List<String> gtfsStopIds){
    gtfsStopIds.forEach(this::activateExtendedLoggingForGtfsZone);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void logSettings(int level) {
    LOGGER.info(LoggingUtils.settingsHeader("GTFS Zoning Reader Settings"));
    super.logSettings(level);
  }

  /**
   * Provide GTFS stop ids that we are not to parse as public transport infrastructure, for example
   * when we know the stop is problematic and we want to avoid any warnings in our output
   *
   * @param gtfsStopIds to exclude
   */
  @CoveredBySettingsKey("gtfsStopsExcludedFromParsing")
  public void excludeGtfsStopsById(final String... gtfsStopIds) {
    excludeGtfsStopsById(Arrays.asList(gtfsStopIds));
  }

  /**
   * Provide GTFS stop ids that we are not to parse as public transport infrastructure, for example
   * when we know the stop is problematic and we want to avoid any warnings in our output
   *
   * @param gtfsStopIds to exclude
   */
  @CoveredBySettingsKey("gtfsStopsExcludedFromParsing")
  public void excludeGtfsStopsById(final Collection<String> gtfsStopIds) {
    gtfsStopIds.forEach(this::excludeGtfsStopById);
  }

  /**
   * Provide id of GTFS stop that we are not to parse as public transport infrastructure, for example
   * when we know the stop is problematic and we want to avoid any warnings in our output
   *
   * @param gtfsStopId to exclude
   */
  @CoveredBySettingsKey("gtfsStopsExcludedFromParsing")
  public void excludeGtfsStopById(final String gtfsStopId) {
    excludeGtfsStopFromParsing(UserOverride.of(gtfsStopId));
  }

  /**
   * Verify if GTFS stop is marked for exclusion during parsing
   *
   * @param gtfsStopId to verify
   * @return true when excluded false otherwise
   */
  public boolean isExcludedGtfsStop(String gtfsStopId) {
    return getGtfsStopsExcludedFromParsing().containsKey(gtfsStopId);
  }

  /**
   * Provide explicit mapping for GtfsStop id (platform, bus_stop, pole, station) to a link by one of its id's
   * This forces the parser to use the nominated link as the access link for the GTFS stop.
   * <p>
   * This  is only considered for GTFS stops that could not be matched to existing transfer zones already present in
   * the network since it is assumed existing transfer zones have a correct mapping to the network already
   * </p>
   *
   * @param gtfsStopId   GTFS stop id to provide link mapping for
   * @param linkId       link id to map to, written as text
   * @param idMapperType which id of the link to use
   */
  @CoveredBySettingsKey("linkOfGtfsStopOverrides")
  public void overwriteGtfsStopToLinkMapping(
      final String gtfsStopId, final Object linkId, final IdMapperType idMapperType) {
    overrideLinkOfGtfsStops(idMapperType,
        Collections.singletonMap(gtfsStopId, UserOverride.of(linkId == null ? null : linkId.toString())));
  }

  /**
   * Verify if GTFS stop id is marked for overwritten link mapping
   *
   * @param gtfsStopId GTFS stop id to verify
   * @return true when present, false otherwise
   */
  public boolean hasOverwrittenGtfsStopToLinkMapping(final String gtfsStopId) {
    return getOverwrittenGtfsStopToLinkMapping(gtfsStopId) != null;
  }

  /**
   * Collect overwritten link id information for GTFS stop id (if present)
   *
   * @param gtfsStopId GTFS stop id to get mapping for
   * @return the link id and the kind of id it is, null when none was given
   */
  public Pair<String, IdMapperType> getOverwrittenGtfsStopToLinkMapping(final String gtfsStopId) {
    var linkIdAndType = findLinkOfGtfsStopOverride(gtfsStopId);
    return linkIdAndType == null ? null : Pair.of(linkIdAndType.first().getValue(), linkIdAndType.second());
  }

  /**
   * The reason the link of a GTFS stop was given, for telling the user why a correction that could not be carried out
   * was there
   *
   * @param gtfsStopId GTFS stop id to get the reason for
   * @return the reason, {@link UserOverride#REASON_UNKNOWN} when none was given, null when no link was given
   */
  public String getOverwrittenGtfsStopToLinkMappingReasonOrUnknown(final String gtfsStopId) {
    var linkIdAndType = findLinkOfGtfsStopOverride(gtfsStopId);
    return linkIdAndType == null ? null : linkIdAndType.first().getReasonOrUnknown();
  }

  /**
   * Log the chosen PLANit link (and its ids) to the user for the given GTFS stop, so it can be manually verified what
   * the algorithm has chosen from the logs
   *
   * @param gtfsStopIds to log mapping for
   */
  @CoveredBySettingsKey("logGtfsStopToLinkMapping")
  public void addLogGtfsStopToLinkMapping(final String... gtfsStopIds) {
    addLogGtfsStopToLinkMapping(Arrays.asList(gtfsStopIds));
  }

  /**
   * Log the chosen PLANit link (and its ids) to the user for the given GTFS stop, so it can be manually verified what
   * the algorithm has chosen from the logs
   *
   * @param gtfsStopIds to log mapping for
   */
  @CoveredBySettingsKey("logGtfsStopToLinkMapping")
  public void addLogGtfsStopToLinkMapping(final List<String> gtfsStopIds) {
    gtfsStopIds.forEach(gtfsStopId -> addLogGtfsStopToLinkMapping(gtfsStopId));
  }

  /**
   * Verify if GTFS stop id is marked for logging the link mapping
   *
   * @param gtfsStopId GTFS stop id to verify
   * @return true when present, false otherwise
   */
  public boolean isLogGtfsStopToLinkMapping(final String gtfsStopId) {
    return getLogGtfsStopToLinkMapping().contains(gtfsStopId);
  }

  /**
   * Flag that given GTFS stop may not be mapped to a transfer zone together with any other (nearby) GTFS stop.
   * If such a situation
   * is identified, a new transfer zone is created instead
   *
   * @param gtfsStopIds GTFS stop id to provide link mapping for
   */
  @CoveredBySettingsKey("gtfsStopsWithoutJointTransferZoneMapping")
  public void disallowGtfsStopToTransferZoneJointMapping(final String... gtfsStopIds) {
    disallowGtfsStopToTransferZoneJointMapping(Arrays.asList(gtfsStopIds));
  }

  /**
   * Flag that given GTFS stop may not be mapped to a transfer zone together with any other (nearby) GTFS stop.
   * If such a situation
   * is identified, a new transfer zone is created instead
   *
   * @param gtfsStopIds GTFS stop id to provide link mapping for
   */
  @CoveredBySettingsKey("gtfsStopsWithoutJointTransferZoneMapping")
  public void disallowGtfsStopToTransferZoneJointMapping(final List<String> gtfsStopIds) {
    gtfsStopIds.forEach(gtfsStopId -> disallowGtfsStopToTransferZoneJointMapping(UserOverride.of(gtfsStopId)));
  }


  /** Verify if GTFS stop id is marked for overwritten link mapping
   *
   * @param gtfsStopId GTFS stop id to verify
   * @return true when present, false otherwise
   */
  public boolean isDisallowGtfsStopToTransferZoneJointMapping(final String gtfsStopId) {
    return getGtfsStopsWithoutJointTransferZoneMapping().containsKey(gtfsStopId);
  }

  /**
   * Flag that given GTFS stop must trigger creation of a new transfer zone, so do not attempt to map it to any
   * existing transfer zones.
   *
   * @param gtfsStopIds GTFS stop id to provide link mapping for
   */
  @CoveredBySettingsKey("gtfsStopsWithNewTransferZone")
  public void forceCreateNewTransferZoneForGtfsStops(final String... gtfsStopIds) {
    forceCreateNewTransferZoneForGtfsStops(Arrays.asList(gtfsStopIds));
  }

  /**
   * Flag that given GTFS stop must trigger creation of a new transfer zone, so do not attempt to map it to any
   * existing transfer zones.
   *
   * @param gtfsStopIds GTFS stop id to provide link mapping for
   */
  @CoveredBySettingsKey("gtfsStopsWithNewTransferZone")
  public void forceCreateNewTransferZoneForGtfsStops(final List<String> gtfsStopIds) {
    gtfsStopIds.forEach(gtfsStopId -> forceCreateNewTransferZoneForGtfsStop(UserOverride.of(gtfsStopId)));
  }


  /** Verify if GTFS stop id is marked for overwritten link mapping
   *
   * @param gtfsStopId GTFS stop id to verify
   * @return true when present, false otherwise
   */
  public boolean isForceCreateNewTransferZoneForGtfsStop(final String gtfsStopId) {
    return getGtfsStopsWithNewTransferZone().containsKey(gtfsStopId);
  }

}
