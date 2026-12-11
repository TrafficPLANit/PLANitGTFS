package org.goplanit.gtfs.converter.service;

import org.goplanit.gtfs.converter.GtfsReaderSettingsSchema;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.ProblemsRunTimeException;
import org.goplanit.utils.id.ExternalIdAble;
import org.goplanit.utils.misc.LoggingUtils;
import org.goplanit.utils.misc.UrlUtils;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.settings.SettingsSource;
import org.goplanit.utils.settings.SettingsYamlLoader;
import org.goplanit.utils.settings.UserOverride;
import org.goplanit.utils.settings.annotations.CoveredBySettingsKey;
import org.goplanit.utils.settings.annotations.SettingsKeyLevel;
import org.goplanit.utils.settings.annotations.SettingsSection;
import org.goplanit.utils.settings.annotations.SettingsTopLevelValue;

import java.net.URL;
import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Configurable settings for the Gtfs to PLANit routed services reader
 * <p>
 * Their keys are on {@link GtfsServicesReaderYamlKeyedSettings}, in the services section of a GTFS settings file, and
 * the keys every GTFS reader shares at its top level; these settings add what code needs on top: conveniences giving
 * several values at once, and the questions the reader asks of the settings
 * </p>
 *
 * @author markr
 *
 */
@SettingsSection(key = "services", level = SettingsKeyLevel.STANDARD, description = "The settings of reading the " +
    "services: the day, the time periods and the routes read, and what is logged")
public class GtfsServicesReaderSettings extends GtfsServicesReaderYamlKeyedSettings {

  /** Logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsServicesReaderSettings.class.getCanonicalName());

  /* configure how to obtain GTFS_STOP_IDs from PLANit service nodes */
  private static final Function<ServiceNode, String> GET_SERVICENODE_TO_GTFS_STOP_ID_FUNCTION =
      ExternalIdAble::getExternalId;

  /**
   * Validate the settings, log issues found
   *
   * @return false if not valid
   */
  protected boolean validate() {
    if(getDayOfWeek() == null){
      LOGGER.severe("Day of week not chosen for GTFS services reader settings, unable to continue");
      return false;
    }

    return true;
  }

  /**
   * Services reader settings made from settings files, such as
   * <pre>
   * planitGtfsReaderSettings: 1
   * country: Australia
   * inputSource: sydney.zip
   * services:
   *   dayOfWeek: THURSDAY
   * </pre>
   * <p>
   * The sources apply in order, a later one winning for a replacing key.
   * </p>
   *
   * @param sources in the order they apply
   * @return the settings
   * @throws ProblemsRunTimeException holding every problem found in the sources
   */
  public static GtfsServicesReaderSettings createFromYaml(List<SettingsSource> sources) {
    return new SettingsYamlLoader(GtfsReaderSettingsSchema.SCHEMA, sources).create(GtfsServicesReaderSettings.class);
  }

  /**
   * Provides access to how GTFS STOP IDS can be extracted from service nodes when service nodes are
   * created using these settings
   *
   * @return function that maps service node to its GTFS_STOP_ID
   */
  public static Function<ServiceNode, String> getServiceNodeToGtfsStopIdMapping(){
    return GET_SERVICENODE_TO_GTFS_STOP_ID_FUNCTION;
  }

  /** Constructor without a country, the extended route types mapped, the input source and other settings to be
   * populated afterwards */
  public GtfsServicesReaderSettings() {
    this(DEFAULT_ROUTE_TYPE_CHOICE);
  }

  /** Constructor with the route types mapped by the choice given, the input source and other settings to be populated
   * afterwards
   *
   * @param routeTypeChoice to apply
   */
  public GtfsServicesReaderSettings(
      @SettingsTopLevelValue(key = ROUTE_TYPE_CHOICE_KEY, description = ROUTE_TYPE_CHOICE_DESCRIPTION)
      RouteTypeChoice routeTypeChoice) {
    this((URL) null, DEFAULT_COUNTRY_NAME, null, routeTypeChoice);
  }

  /** Constructor with user defined source locale, the input source and other settings are required to be populated by
   * the user afterwards
   *
   * @param countryName to base source locale on
   */
  public GtfsServicesReaderSettings(String countryName) {
    this((URL) null, countryName, null, DEFAULT_ROUTE_TYPE_CHOICE);
  }

  /** Constructor with user defined source locale, input location and route choice type info
   *
   * @param inputSource to use
   * @param countryName to base source locale on
   * @param routeTypeChoice to apply
   */
  public GtfsServicesReaderSettings(String inputSource, String countryName, RouteTypeChoice routeTypeChoice) {
    this(inputSource, countryName, null, routeTypeChoice);
  }

  /** Constructor with user defined source locale
   *
   * @param inputSource to use
   * @param countryName to base source locale on
   * @param dayOfWeekFilter to use
   * @param routeTypeChoice to apply
   */
  public GtfsServicesReaderSettings(
      String inputSource, String countryName, DayOfWeek dayOfWeekFilter, RouteTypeChoice routeTypeChoice) {
    this( (URL) (inputSource==null ? null : UrlUtils.createFrom(inputSource)),
        countryName, dayOfWeekFilter, routeTypeChoice);
  }

  /** Constructor with user defined source locale
   *
   * @param inputSource to use
   * @param countryName to base source locale on
   * @param dayOfWeekFilter to use
   * @param routeTypeChoice to apply
   */
  public GtfsServicesReaderSettings(
      URL inputSource, String countryName, DayOfWeek dayOfWeekFilter, RouteTypeChoice routeTypeChoice) {
    super(inputSource, countryName, routeTypeChoice);
    setDayOfWeek(dayOfWeekFilter);
  }

  /**
   * Do not read the GTFS routes of the names given, besides those given before, a name left out matching any, so the
   * short name 431 alone leaves out every route 431
   *
   * @param shortName of the routes, null to match any
   * @param longName of the routes, null to match any
   * @throws IllegalArgumentException storing nothing, when neither name is given
   */
  @CoveredBySettingsKey("gtfsRoutesExcluded")
  public void excludeGtfsRoute(String shortName, String longName){
    excludeGtfsRoute(UserOverride.of(GtfsRouteNames.of(shortName, longName)));
  }

  /**
   * Read the GTFS routes of the names given among the only routes read, besides those given before, a name left out
   * matching any, so the short name 431 alone reads every route 431
   *
   * @param shortName of the routes, null to match any
   * @param longName of the routes, null to match any
   * @throws IllegalArgumentException storing nothing, when neither name is given
   */
  @CoveredBySettingsKey("gtfsRoutesIncludedOnly")
  public void includeOnlyGtfsRoute(String shortName, String longName){
    includeOnlyGtfsRoute(GtfsRouteNames.of(shortName, longName));
  }

  /**
   * Log the trips of the GTFS routes of the names given as they are read, a name left out matching any, so the short
   * name 431 alone logs every route 431
   *
   * @param shortName of the routes, null to match any
   * @param longName of the routes, null to match any
   * @throws IllegalArgumentException storing nothing, when neither name is given
   */
  @CoveredBySettingsKey("logGtfsRoutes")
  public void activateLoggingForGtfsRoute(String shortName, String longName){
    activateLoggingForGtfsRoute(GtfsRouteNames.of(shortName, longName));
  }

  /**
   * Find the entry of the routes not read that leaves out a GTFS route: the first, in order, whose names match the
   * route's
   *
   * @param shortName of the route, null when it has none
   * @param longName of the route, null when it has none
   * @return the entry with its reason, null when no entry matches the route
   */
  public UserOverride<GtfsRouteNames> findGtfsRouteExclusion(String shortName, String longName){
    return getGtfsRoutesExcluded().values().stream()
        .filter(exclusion -> exclusion.getValue().matches(shortName, longName))
        .findFirst()
        .orElse(null);
  }

  /**
   * Verify if a GTFS route is among the only routes read
   *
   * @param shortName of the route, null when it has none
   * @param longName of the route, null when it has none
   * @return true when an entry of the only routes read matches the route, or there are none, false otherwise
   */
  public boolean isGtfsRouteAmongOnlyRoutesRead(String shortName, String longName){
    return getGtfsRoutesIncludedOnly().isEmpty() ||
        getGtfsRoutesIncludedOnly().stream().anyMatch(routeNames -> routeNames.matches(shortName, longName));
  }

  /**
   * Verify if a GTFS route is included: not left out, and among the only routes read
   *
   * @param shortName of the route, null when it has none
   * @param longName of the route, null when it has none
   * @return true when included, false otherwise
   */
  public boolean isGtfsRouteIncluded(String shortName, String longName){
    return findGtfsRouteExclusion(shortName, longName) == null && isGtfsRouteAmongOnlyRoutesRead(shortName, longName);
  }

  /**
   * Verify if the trips of a GTFS route are logged as they are read
   *
   * @param shortName of the route, null when it has none
   * @param longName of the route, null when it has none
   * @return true when an entry of the routes logged matches the route, false otherwise
   */
  public boolean isActivatedLoggingForGtfsRoute(String shortName, String longName){
    return getLogGtfsRoutes().stream().anyMatch(routeNames -> routeNames.matches(shortName, longName));
  }

  /**
   * Check whether any time periods are being filtered
   *
   * @return true when filters are set, false otherwise
   */
  public boolean hasTimePeriodFilters() {
    return !getTimePeriodFilters().isEmpty();
  }

  /**
   * Log settings used
   */
  @Override
  public void logSettings(int level) {
    LOGGER.info(LoggingUtils.settingsHeader("GTFS Services Reader"));
    super.logSettings(level);
  }

  /**
   * Indicate to log the routes that stop at the given GTFS stops (within selected time period(s). Can be useful
   * for debugging purposes.
   *
   * @param gtfsStopIds GTFS stop id to provide stopping GTFS routes for
   */
  @CoveredBySettingsKey("logGtfsStopRoutes")
  public void addLogGtfsStopRoutes(final String... gtfsStopIds) {
    addLogGtfsStopRoutes(Arrays.asList(gtfsStopIds));
  }

  /**
   * Indicate to log the routes that stop at the given GTFS stops (within selected time period(s). Can be useful
   * for debugging purposes.
   *
   * @param gtfsStopIds GTFS stop id to provide stopping GTFS routes for
   */
  @CoveredBySettingsKey("logGtfsStopRoutes")
  public void addLogGtfsStopRoutes(final List<String> gtfsStopIds) {
    gtfsStopIds.forEach(this::addLogGtfsStopRoute);
  }

  /** Verify if GTFS stop id is marked for logging the stopping GTFS routes for
   *
   * @param gtfsStopId GTFS stop id to verify
   * @return true when present, false otherwise
   */
  public boolean isLogGtfsStopRoute(final String gtfsStopId) {
    return getLogGtfsStopRoutes().contains(gtfsStopId);
  }

}
