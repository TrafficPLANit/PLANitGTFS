package org.goplanit.gtfs.converter.service;

import org.goplanit.gtfs.converter.GtfsReaderSettings;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.ExceptionUtils;
import org.goplanit.utils.misc.LoggingUtils;
import org.goplanit.utils.misc.StringUtils;
import org.goplanit.utils.misc.binning.Bin;
import org.goplanit.utils.settings.UserOverride;
import org.goplanit.utils.settings.annotations.SettingsKeyEffect;
import org.goplanit.utils.settings.annotations.SettingsKeyLevel;
import org.goplanit.utils.settings.annotations.SettingsRead;
import org.goplanit.utils.settings.annotations.SettingsWrite;

import java.net.URL;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * The keys of the services section of a GTFS settings file: only the methods of its keys, each write with the read of
 * the same key. {@link GtfsServicesReaderSettings} extends it with what code needs on top.
 * <p>
 * They choose which services are read: the day, the time periods whose departures are read, the routes read, and what
 * is logged about them. The keys every GTFS reader shares are at the top level, on the class this one extends
 * </p>
 *
 * @author markr
 */
public abstract class GtfsServicesReaderYamlKeyedSettings extends GtfsReaderSettings {

  /** Logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsServicesReaderYamlKeyedSettings.class.getCanonicalName());

  /** the day of the week whose services are read, null when not given */
  private DayOfWeek dayOfWeek;

  /** the time periods whose departures are read, end time by start time, all of the day when empty */
  private final SortedMap<LocalTime, LocalTime> timePeriodFilters = new TreeMap<>();

  /** whether trips differing only in their departure times are read as one trip with a departure each */
  private boolean groupIdenticalGtfsTrips = DEFAULT_GROUP_IDENTICAL_GTFS_TRIPS;

  /** whether a trip departing outside the time periods is read from its first stop time departing within one */
  private boolean includePartialGtfsTripsIfStopsInTimePeriod =
      DEFAULT_INCLUDE_PARTIAL_GTFS_TRIPS_IF_STOPS_IN_TIME_PERIOD;

  /** the routes not read, each by its names, with their reasons */
  private final SortedMap<GtfsRouteNames, UserOverride<GtfsRouteNames>> gtfsRoutesExcluded = new TreeMap<>();

  /** the only routes read, each by its names, every route when empty */
  private final SortedSet<GtfsRouteNames> gtfsRoutesIncludedOnly = new TreeSet<>();

  /** the routes whose trips are logged as they are read, each by its names */
  private final SortedSet<GtfsRouteNames> logGtfsRoutes = new TreeSet<>();

  /** the stops whose routes are logged once read, by GTFS stop id */
  private final SortedSet<String> logGtfsStopRoutes = new TreeSet<>();

  /**
   * Constructor
   *
   * @param inputSource to use, null when not known yet
   * @param countryName of the feed
   * @param routeTypeChoice which route types are mapped to PLANit modes
   */
  protected GtfsServicesReaderYamlKeyedSettings(URL inputSource, String countryName, RouteTypeChoice routeTypeChoice) {
    super(inputSource, countryName, routeTypeChoice);
  }

  /** by default, GTFS trips identical but for their departure times are read as one trip with a departure each */
  public static final boolean DEFAULT_GROUP_IDENTICAL_GTFS_TRIPS = true;

  /** by default, a trip is read from its first stop time departing within the time periods */
  public static final boolean DEFAULT_INCLUDE_PARTIAL_GTFS_TRIPS_IF_STOPS_IN_TIME_PERIOD = true;

  /**
   * The day of the week whose services are read
   *
   * @return the day, null when not given
   */
  @SettingsRead(key = "dayOfWeek")
  public DayOfWeek getDayOfWeek() {
    return dayOfWeek;
  }

  /**
   * Set the day of the week whose services are read, which the reader needs
   *
   * @param dayOfWeek to read the services of
   */
  @SettingsWrite(key = "dayOfWeek", level = SettingsKeyLevel.STANDARD,
      description = "The day of the week whose services are read; required")
  public void setDayOfWeek(DayOfWeek dayOfWeek) {
    this.dayOfWeek = dayOfWeek;
  }

  /**
   * The time periods whose departures are read
   *
   * @return the end time of each period by its start time, in order, unmodifiable; empty when every departure of the
   *     day is read
   */
  @SettingsRead(key = "timePeriodFilters")
  public SortedMap<LocalTime, LocalTime> getTimePeriodFilters() {
    return Collections.unmodifiableSortedMap(timePeriodFilters);
  }

  /**
   * Read the departures of a time period, besides those of the periods given before; a period starting when one given
   * before starts replaces it
   *
   * @param startTimeWithinDay of the period, included
   * @param endTimeWithinDay of the period, included
   * @throws IllegalArgumentException changing nothing, when a time is not given, the period ends before it starts, or
   *     it overlaps another period
   */
  @SettingsWrite(key = "timePeriodFilters", effect = SettingsKeyEffect.PUT_EACH, level = SettingsKeyLevel.STANDARD,
      description = "The time periods whose departures are read, each start time with its end time, such as " +
          "\"06:00\": \"09:59:59\"; without them, every departure of the day")
  public void addTimePeriodFilter(LocalTime startTimeWithinDay, LocalTime endTimeWithinDay) {
    ExceptionUtils.throwIllegalArgumentIf(startTimeWithinDay == null || endTimeWithinDay == null,
        "A time period is given by its start and end time");
    ExceptionUtils.throwIllegalArgumentIf(endTimeWithinDay.isBefore(startTimeWithinDay),
        "Time period from %s ends before it starts, at %s", startTimeWithinDay, endTimeWithinDay);
    var secondsOfDay = Bin.of(startTimeWithinDay.toSecondOfDay(), endTimeWithinDay.toSecondOfDay());
    for (var period : timePeriodFilters.entrySet()) {
      /* the one starting at the same time is replaced, so it is no overlap */
      boolean overlaps = !period.getKey().equals(startTimeWithinDay) &&
          secondsOfDay.overlaps(Bin.of(period.getKey().toSecondOfDay(), period.getValue().toSecondOfDay()));
      ExceptionUtils.throwIllegalArgumentIf(overlaps,
          "Time period from %s to %s overlaps the time period from %s to %s",
          startTimeWithinDay, endTimeWithinDay, period.getKey(), period.getValue());
    }
    timePeriodFilters.put(startTimeWithinDay, endTimeWithinDay);
  }

  /**
   * Whether trips differing only in their departure times are read as one trip with a departure each
   *
   * @return true when grouped, false otherwise
   */
  @SettingsRead(key = "groupIdenticalGtfsTrips")
  public boolean isGroupIdenticalGtfsTrips() {
    return groupIdenticalGtfsTrips;
  }

  /**
   * Set whether trips differing only in their departure times are read as one trip with a departure each
   *
   * @param groupIdenticalGtfsTrips true to group them
   */
  @SettingsWrite(key = "groupIdenticalGtfsTrips", level = SettingsKeyLevel.UNCOMMON, description = "Read GTFS trips " +
      "that differ only in their departure times as one trip with a departure each")
  public void setGroupIdenticalGtfsTrips(boolean groupIdenticalGtfsTrips) {
    this.groupIdenticalGtfsTrips = groupIdenticalGtfsTrips;
  }

  /**
   * Whether a trip departing outside the time periods is read from its first stop time departing within one
   *
   * @return true when read so, false when such a trip is not read
   */
  @SettingsRead(key = "includePartialGtfsTripsIfStopsInTimePeriod")
  public boolean isIncludePartialGtfsTripsIfStopsInTimePeriod() {
    return includePartialGtfsTripsIfStopsInTimePeriod;
  }

  /**
   * Set whether a trip departing outside the time periods is read from its first stop time departing within one
   *
   * @param includePartialGtfsTripsIfStopsInTimePeriod true to read it so, false not to read such a trip
   */
  @SettingsWrite(key = "includePartialGtfsTripsIfStopsInTimePeriod", level = SettingsKeyLevel.UNCOMMON,
      description = "Read a trip departing outside the time periods from its first stop time departing within one; " +
          "when false, such a trip is not read")
  public void setIncludePartialGtfsTripsIfStopsInTimePeriod(boolean includePartialGtfsTripsIfStopsInTimePeriod) {
    this.includePartialGtfsTripsIfStopsInTimePeriod = includePartialGtfsTripsIfStopsInTimePeriod;
  }

  /**
   * Every entry of the routes not read, each by its names with its reason, see {@link #excludeGtfsRoute(UserOverride)}
   *
   * @return the entries by their names, in order, unmodifiable, empty when none
   */
  @SettingsRead(key = "gtfsRoutesExcluded")
  public Map<GtfsRouteNames, UserOverride<GtfsRouteNames>> getGtfsRoutesExcluded() {
    return Collections.unmodifiableMap(gtfsRoutesExcluded);
  }

  /**
   * Do not read the routes of the names given, a name left out matching any, so the short name 431 alone leaves out
   * every route 431; each route left out is recorded in the diagnostics with the entry that left it out, and listed
   * one by one when {@link #isPersistByDesignIssues()}. Giving the same names again replaces the reason given before
   *
   * @param gtfsRouteNames of the routes, with the reason when there is one
   * @throws IllegalArgumentException storing nothing, when no names are given
   */
  @SettingsWrite(key = "gtfsRoutesExcluded", effect = SettingsKeyEffect.ADD_EACH, level = SettingsKeyLevel.UNCOMMON,
      description = "GTFS routes not read, each by its shortName, longName or both, such as {shortName: \"431\", " +
          "longName: City Martin Place to Glebe Point}; a name left out matches any, so {shortName: \"431\"} leaves " +
          "out every route 431, each listed in the diagnostics with the entry that left it out when " +
          "persistByDesignIssues is on; each with an optional reason")
  public void excludeGtfsRoute(UserOverride<GtfsRouteNames> gtfsRouteNames) {
    ExceptionUtils.throwIllegalArgumentIf(gtfsRouteNames == null || gtfsRouteNames.getValue() == null,
        "No GTFS route names given");
    gtfsRoutesExcluded.put(gtfsRouteNames.getValue(), gtfsRouteNames);
  }

  /**
   * The entries of the only routes read, each by its names
   *
   * @return the entries, in order, unmodifiable, empty when every route is read
   */
  @SettingsRead(key = "gtfsRoutesIncludedOnly")
  public SortedSet<GtfsRouteNames> getGtfsRoutesIncludedOnly() {
    return Collections.unmodifiableSortedSet(gtfsRoutesIncludedOnly);
  }

  /**
   * Read the routes of the names given among the only routes read, besides those given before, a name left out
   * matching any, so the short name 431 alone reads every route 431; every other route is left out, recorded in the
   * diagnostics
   *
   * @param gtfsRouteNames of the routes
   * @throws IllegalArgumentException storing nothing, when no names are given
   */
  @SettingsWrite(key = "gtfsRoutesIncludedOnly", effect = SettingsKeyEffect.ADD_EACH,
      level = SettingsKeyLevel.UNCOMMON,
      description = "The only GTFS routes read, each by its shortName, longName or both; a name left out matches " +
          "any, so {shortName: \"431\"} reads every route 431; without them, every route")
  public void includeOnlyGtfsRoute(GtfsRouteNames gtfsRouteNames) {
    ExceptionUtils.throwIllegalArgumentIf(gtfsRouteNames == null, "No GTFS route names given");
    gtfsRoutesIncludedOnly.add(gtfsRouteNames);
  }

  /**
   * The entries of the routes whose trips are logged as they are read, each by its names
   *
   * @return the entries, in order, unmodifiable
   */
  @SettingsRead(key = "logGtfsRoutes")
  public SortedSet<GtfsRouteNames> getLogGtfsRoutes() {
    return Collections.unmodifiableSortedSet(logGtfsRoutes);
  }

  /**
   * Log the trips of the routes of the names given as they are read, a name left out matching any, so the short name
   * 431 alone logs every route 431
   *
   * @param gtfsRouteNames of the routes
   * @throws IllegalArgumentException storing nothing, when no names are given
   */
  @SettingsWrite(key = "logGtfsRoutes", effect = SettingsKeyEffect.ADD_EACH, level = SettingsKeyLevel.RARE,
      description = "GTFS routes whose trips are logged as they are read, each by its shortName, longName or both; a " +
          "name left out matches any, so {shortName: \"431\"} logs every route 431")
  public void activateLoggingForGtfsRoute(GtfsRouteNames gtfsRouteNames) {
    ExceptionUtils.throwIllegalArgumentIf(gtfsRouteNames == null, "No GTFS route names given");
    logGtfsRoutes.add(gtfsRouteNames);
  }

  /**
   * The stops whose routes are logged once read, by GTFS stop id
   *
   * @return the stop ids, in order, unmodifiable
   */
  @SettingsRead(key = "logGtfsStopRoutes")
  public SortedSet<String> getLogGtfsStopRoutes() {
    return Collections.unmodifiableSortedSet(logGtfsStopRoutes);
  }

  /**
   * Log the routes stopping at a stop once read, within the time periods chosen
   *
   * @param gtfsStopId of the stop
   * @throws IllegalArgumentException storing nothing, when no stop id is given
   */
  @SettingsWrite(key = "logGtfsStopRoutes", effect = SettingsKeyEffect.ADD_EACH, level = SettingsKeyLevel.RARE,
      description = "GTFS stops, by id, whose routes are logged once read")
  public void addLogGtfsStopRoute(String gtfsStopId) {
    ExceptionUtils.throwIllegalArgumentIf(gtfsStopId == null, "No GTFS stop id given");
    logGtfsStopRoutes.add(gtfsStopId);
  }

  /**
   * Put back every key of the services section at its default, besides what the keys every GTFS reader shares put back
   */
  @Override
  public void reset() {
    super.reset();
    this.dayOfWeek = null;
    this.timePeriodFilters.clear();
    this.groupIdenticalGtfsTrips = DEFAULT_GROUP_IDENTICAL_GTFS_TRIPS;
    this.includePartialGtfsTripsIfStopsInTimePeriod = DEFAULT_INCLUDE_PARTIAL_GTFS_TRIPS_IF_STOPS_IN_TIME_PERIOD;
    this.gtfsRoutesExcluded.clear();
    this.gtfsRoutesIncludedOnly.clear();
    this.logGtfsRoutes.clear();
    this.logGtfsStopRoutes.clear();
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void logSettings(int level) {
    super.logSettings(level);
    LOGGER.info(LoggingUtils.settingsValue(
        "Day of week", dayOfWeek == null ? null : dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH), level));
    if (timePeriodFilters.isEmpty()) {
      LOGGER.info(LoggingUtils.settingsValue("Time periods", "ALL - NO FILTER", level));
    } else {
      LOGGER.info(LoggingUtils.settingsSection("Time periods", level));
      timePeriodFilters.forEach((start, end) -> LOGGER.info(LoggingUtils.settingsEntry(
          String.format("Start-time: %s End-time: %s", start.format(DateTimeFormatter.ISO_LOCAL_TIME),
              end.format(DateTimeFormatter.ISO_LOCAL_TIME)), level + 1)));
    }
    /* the names of an entry are separated by a comma, so the entries are separated by a semicolon */
    if (!gtfsRoutesIncludedOnly.isEmpty()) {
      LOGGER.info(LoggingUtils.settingsValue("Only include GTFS routes",
          String.join("; ", StringUtils.toStrings(gtfsRoutesIncludedOnly.toArray())), level));
    }
    if (!gtfsRoutesExcluded.isEmpty()) {
      LOGGER.info(LoggingUtils.settingsValue("Exclude GTFS routes",
          String.join("; ", StringUtils.toStrings(gtfsRoutesExcluded.keySet().toArray())), level));
    }
    LOGGER.info(LoggingUtils.settingsValue("Consolidate identical GTFS trips", isGroupIdenticalGtfsTrips(), level));
    LOGGER.info(LoggingUtils.settingsValue(
        "Include partial GTFS trips in time period", isIncludePartialGtfsTripsIfStopsInTimePeriod(), level));
    if (!logGtfsRoutes.isEmpty()) {
      LOGGER.info(LoggingUtils.settingsSection("Tracked GTFS routes", level));
      logGtfsRoutes.forEach(routeNames -> LOGGER.info(LoggingUtils.settingsEntry(
          String.format("Tracking GTFS route %s information while parsing", routeNames), level + 1)));
    }
  }
}
