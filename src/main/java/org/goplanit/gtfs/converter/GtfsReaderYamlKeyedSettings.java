package org.goplanit.gtfs.converter;

import org.goplanit.converter.FileBasedConverterReaderSettings;
import org.goplanit.converter.utils.ProjectedBoundingAreaHelper;
import org.goplanit.gtfs.converter.diagnostics.GtfsDiagnosticsBase;
import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.ExceptionUtils;
import org.goplanit.utils.locale.CountryNames;
import org.goplanit.utils.misc.LogCollator;
import org.goplanit.utils.misc.LoggingUtils;
import org.goplanit.utils.mode.PredefinedModeType;
import org.goplanit.utils.settings.annotations.SettingsHeader;
import org.goplanit.utils.settings.annotations.SettingsKeyEffect;
import org.goplanit.utils.settings.annotations.SettingsKeyLevel;
import org.goplanit.utils.settings.annotations.SettingsRead;
import org.goplanit.utils.settings.annotations.SettingsWrite;
import org.locationtech.jts.geom.Polygon;

import java.net.URL;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * The keys at the top level of a GTFS settings file, which the services and the stops settings share, and the route
 * type choice the constructors of their settings take: only the methods of its keys, each write with the read of the
 * same key, and the read of the route type choice. {@link GtfsReaderSettings} extends it with what code needs on top.
 * <p>
 * The services and the stops settings both extend {@link GtfsReaderSettings}, so a key here is given once, at the top
 * level of a file under the header this class gives, and applies to both: the feed, the country, the area, the route
 * types read and the diagnostics, which an intermodal reader needs the same for its services and its stops. The
 * route types read are checked against the PLANit modes the route type choice maps each route type to, which the
 * constructor is given, and the stops settings share the route types of the services settings they are made with
 * </p>
 *
 * @author markr
 */
@SettingsHeader(key = "planitGtfsReaderSettings", version = 1)
public abstract class GtfsReaderYamlKeyedSettings extends FileBasedConverterReaderSettings {

  /** logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsReaderYamlKeyedSettings.class.getCanonicalName());

  /** which route types are mapped to PLANit modes, the original or the extended ones */
  private final RouteTypeChoice routeTypeChoice;

  /** the PLANit modes of each route type the route type choice maps, the primary one first, unmodifiable */
  private final Map<RouteType, List<PredefinedModeType>> defaultModeMappings;

  /** the route types read, shared with the stops settings made with the services settings */
  private final SortedSet<RouteType> activatedGtfsModes;

  /** the country of the feed */
  private String countryName = DEFAULT_COUNTRY_NAME;

  /** the area to read, null when not given */
  private Polygon boundingArea;

  /** furthest outside the area a ferry stop is still read, in metres */
  private double maxFerryDistanceOutsideBoundingAreaMeters = DEFAULT_MAX_FERRY_DISTANCE_OUTSIDE_BOUNDING_AREA_METERS;

  /** whether to write the per entity detail behind the logged summary to disk */
  private boolean persistDiagnostics = DEFAULT_PERSIST_DIAGNOSTICS;

  /** directory the diagnostics are written to, null when not given */
  private String diagnosticsOutputDirectory;

  /** whether the persisted detail lists what the run was asked to leave out entity by entity */
  private boolean persistByDesignIssues = DEFAULT_PERSIST_BY_DESIGN_ISSUES;

  /** how many occurrences of each issue are kept for reporting */
  private int diagnosticsRetentionLimit = DEFAULT_DIAGNOSTICS_RETENTION_LIMIT;

  /** how many entity ids each reported issue lists in the log */
  private int diagnosticsSampleSize = DEFAULT_DIAGNOSTICS_SAMPLE_SIZE;

  /**
   * Refuse a route type that is not given or that no PLANit mode is mapped to
   *
   * @param routeType to check
   * @throws IllegalArgumentException naming the route type, when it is null or has no PLANit mode
   */
  private void throwIfNotMapped(RouteType routeType) {
    ExceptionUtils.throwIllegalArgumentIf(routeType == null, "No GTFS route type given");
    ExceptionUtils.throwIllegalArgumentIf(!defaultModeMappings.containsKey(routeType),
        "GTFS route type %s has no PLANit mode for route type choice %s", routeType, routeTypeChoice);
  }

  /**
   * Constructor
   *
   * @param inputSource to use, null when not known yet
   * @param countryName of the feed
   * @param routeTypeChoice which route types are mapped to PLANit modes
   * @param defaultModeMappings the PLANit modes of each route type the choice maps, unmodifiable; every route type in
   *     it is read until the settings say otherwise
   */
  protected GtfsReaderYamlKeyedSettings(URL inputSource, String countryName, RouteTypeChoice routeTypeChoice,
      Map<RouteType, List<PredefinedModeType>> defaultModeMappings) {
    super(inputSource);
    this.countryName = countryName;
    this.routeTypeChoice = routeTypeChoice;
    this.defaultModeMappings = defaultModeMappings;
    this.activatedGtfsModes = new TreeSet<>(defaultModeMappings.keySet());
  }

  /**
   * Constructor sharing the route type choice, the mapping and the route types read of other settings, so changing the
   * route types of either changes both, with their input source and country
   *
   * @param other to share the route types of
   */
  protected GtfsReaderYamlKeyedSettings(GtfsReaderYamlKeyedSettings other) {
    super(other.getInputSource());
    this.countryName = other.countryName;
    this.routeTypeChoice = other.routeTypeChoice;
    this.defaultModeMappings = other.defaultModeMappings;
    this.activatedGtfsModes = other.activatedGtfsModes;
  }

  /**
   * The folder the diagnostics are written to: the one given, else {@code gtfs_diagnostics} in the working folder
   *
   * @return the folder
   */
  protected String getDiagnosticsOutputDirectoryOrDefault() {
    return getDiagnosticsOutputDirectory() == null ?
        DEFAULT_DIAGNOSTICS_OUTPUT_DIRECTORY : getDiagnosticsOutputDirectory();
  }

  /** key at the top level of a settings source giving the route type choice, which the constructors take */
  public static final String ROUTE_TYPE_CHOICE_KEY = "routeTypeChoice";

  /** what the route type choice key sets, written above it in a settings file, given by the constructors taking it */
  public static final String ROUTE_TYPE_CHOICE_DESCRIPTION = "Which GTFS route types are mapped to PLANit modes: " +
      "ORIGINAL, the route types of the GTFS reference, or EXTENDED, those and the extended route types";

  /** by default the extended route types are mapped, and the original ones with them */
  public static final RouteTypeChoice DEFAULT_ROUTE_TYPE_CHOICE = RouteTypeChoice.EXTENDED;

  /** by default the feed is of no country in particular */
  public static final String DEFAULT_COUNTRY_NAME = CountryNames.GLOBAL;

  /** by default ferry stops this far outside the area are still read, as water is often outside a zoning */
  public static final double DEFAULT_MAX_FERRY_DISTANCE_OUTSIDE_BOUNDING_AREA_METERS =
      ProjectedBoundingAreaHelper.DEFAULT_MAX_FERRY_DISTANCE_OUTSIDE_BOUNDING_AREA_M;

  /** by default the per entity detail behind the logged summary is written to disk */
  public static final boolean DEFAULT_PERSIST_DIAGNOSTICS = true;

  /** the folder the diagnostics are written to when none is given, in the working folder */
  public static final String DEFAULT_DIAGNOSTICS_OUTPUT_DIRECTORY = "gtfs_diagnostics";

  /** by default what the run was asked to leave out is counted but not listed entity by entity */
  public static final boolean DEFAULT_PERSIST_BY_DESIGN_ISSUES = false;

  /** by default this many occurrences of each issue are kept */
  public static final int DEFAULT_DIAGNOSTICS_RETENTION_LIMIT = GtfsDiagnosticsBase.DEFAULT_MAX_RETAINED_PER_ISSUE;

  /** by default each reported issue lists this many entity ids in the log */
  public static final int DEFAULT_DIAGNOSTICS_SAMPLE_SIZE = LogCollator.DEFAULT_LOG_SAMPLE_SIZE_OF_RETAINED;

  /**
   * Set the input source to use, the key described for GTFS, which reads a zip file or a folder
   *
   * @param inputSource to use
   */
  @Override
  @SettingsWrite(key = "inputSource", level = SettingsKeyLevel.STANDARD, description = "The GTFS feed to read, a zip " +
      "file or a folder, as a path relative to this settings file or a URL")
  public void setInputSource(final URL inputSource) {
    super.setInputSource(inputSource);
  }

  /**
   * Which route types are mapped to PLANit modes, set by the constructor
   *
   * @return the route type choice
   */
  @SettingsRead(key = ROUTE_TYPE_CHOICE_KEY)
  public RouteTypeChoice getRouteTypeChoice() {
    return routeTypeChoice;
  }

  /**
   * The country of the feed, which tells the side of the road its stops are on
   *
   * @return the country name
   */
  @SettingsRead(key = "country")
  public String getCountryName() {
    return countryName;
  }

  /**
   * Set the country of the feed
   *
   * @param countryName its full English name, such as Australia
   */
  @SettingsWrite(key = "country", level = SettingsKeyLevel.STANDARD, description = "The country of the feed, by its " +
      "full English name, such as Australia, which tells the side of the road its stops are on")
  public void setCountryName(String countryName) {
    this.countryName = countryName;
  }

  /**
   * The area to read, in degrees of longitude and latitude
   *
   * @return the area, null when not given
   */
  @SettingsRead(key = "boundingArea")
  public Polygon getBoundingArea() {
    return boundingArea;
  }

  /**
   * Set the area to read
   *
   * @param boundingArea in degrees of longitude and latitude, null for none
   */
  @SettingsWrite(key = "boundingArea", level = SettingsKeyLevel.STANDARD, description = "The area to read, as a box " +
      "(west, east, south and north) or a polygon (as WKT), in degrees of longitude and latitude; without it, the " +
      "extent of the network the services are added to")
  public void setBoundingArea(final Polygon boundingArea) {
    this.boundingArea = boundingArea;
  }

  /**
   * The GTFS route types read
   *
   * @return the route types, in their order, unmodifiable
   */
  @SettingsRead(key = "routeTypes")
  public SortedSet<RouteType> getActivatedGtfsModes() {
    return Collections.unmodifiableSortedSet(activatedGtfsModes);
  }

  /**
   * Read only the route types given, replacing those read before
   *
   * @param routeTypes to read
   * @throws IllegalArgumentException changing nothing, when a route type is null or has no PLANit mode
   */
  @SettingsWrite(key = "routeTypes", level = SettingsKeyLevel.STANDARD, description = "The GTFS route types read, " +
      "replacing the defaults, such as [BUS, RAIL]; by default every route type the route type choice maps to a " +
      "PLANit mode")
  public void deactivateAllModesExcept(final List<RouteType> routeTypes) {
    ExceptionUtils.throwIllegalArgumentIf(routeTypes == null, "No GTFS route types given");
    routeTypes.forEach(this::throwIfNotMapped);
    activatedGtfsModes.clear();
    activatedGtfsModes.addAll(routeTypes);
  }

  /**
   * Read a route type besides those read already
   *
   * @param routeType to read
   * @throws IllegalArgumentException changing nothing, when the route type is null or has no PLANit mode
   */
  @SettingsWrite(key = "routeTypes+", effect = SettingsKeyEffect.ADD_EACH, level = SettingsKeyLevel.STANDARD,
      description = "GTFS route types to read besides those already read")
  public void activateGtfsMode(final RouteType routeType) {
    throwIfNotMapped(routeType);
    activatedGtfsModes.add(routeType);
  }

  /**
   * Do not read a route type
   *
   * @param routeType not to read
   * @throws IllegalArgumentException changing nothing, when the route type is null
   */
  @SettingsWrite(key = "routeTypes-", effect = SettingsKeyEffect.REMOVE_EACH, level = SettingsKeyLevel.STANDARD,
      description = "GTFS route types not to read")
  public void deactivateGtfsMode(final RouteType routeType) {
    ExceptionUtils.throwIllegalArgumentIf(routeType == null, "No GTFS route type given");
    activatedGtfsModes.remove(routeType);
  }

  /**
   * Furthest outside the area a ferry stop is still read, with the ferry services calling at it
   *
   * @return the distance in metres
   */
  @SettingsRead(key = "maxFerryDistanceOutsideBoundingAreaMeters")
  public double getMaxFerryDistanceOutsideBoundingAreaMeters() {
    return maxFerryDistanceOutsideBoundingAreaMeters;
  }

  /**
   * Set how far outside the area a ferry stop is still read
   *
   * @param distanceMeters the distance in metres
   */
  @SettingsWrite(key = "maxFerryDistanceOutsideBoundingAreaMeters", level = SettingsKeyLevel.UNCOMMON,
      description = "Furthest outside the area a ferry stop is still read, with the ferry services calling at it, " +
          "in metres, as the water a ferry crosses is often outside the area")
  public void setMaxFerryDistanceOutsideBoundingAreaMeters(double distanceMeters) {
    this.maxFerryDistanceOutsideBoundingAreaMeters = distanceMeters;
  }

  /**
   * Whether the per entity detail behind the logged summary is written to disk
   *
   * @return true when written, false otherwise
   */
  @SettingsRead(key = "persistDiagnostics")
  public boolean isPersistDiagnostics() {
    return persistDiagnostics;
  }

  /**
   * Set whether to write the per entity detail behind the logged summary to disk
   *
   * @param persistDiagnostics true to write it
   */
  @SettingsWrite(key = "persistDiagnostics", level = SettingsKeyLevel.UNCOMMON, description = "Write the detail " +
      "behind the logged summary of what became of the GTFS entities to files in the diagnostics folder")
  public void setPersistDiagnostics(boolean persistDiagnostics) {
    this.persistDiagnostics = persistDiagnostics;
  }

  /**
   * The folder the diagnostics are written to
   *
   * @return the folder, null when not given
   */
  @SettingsRead(key = "diagnosticsOutputDirectory")
  public String getDiagnosticsOutputDirectory() {
    return diagnosticsOutputDirectory;
  }

  /**
   * Set the folder the diagnostics are written to, as a path, which a settings file gives relative to itself
   *
   * @param diagnosticsOutputDirectory to use, null for none
   */
  @SettingsWrite(key = "diagnosticsOutputDirectory", level = SettingsKeyLevel.UNCOMMON, description = "The " +
      "folder the diagnostics are written to, relative to this settings file; without it, gtfs_diagnostics in " +
      "the working folder")
  public void setDiagnosticsOutputDirectory(Path diagnosticsOutputDirectory) {
    this.diagnosticsOutputDirectory = diagnosticsOutputDirectory == null ? null : diagnosticsOutputDirectory.toString();
  }

  /**
   * Whether the persisted detail lists what the run was asked to leave out entity by entity, those being expected
   * rather than a shortcoming and running to millions of entries on a sizeable feed, while their totals are reported
   * either way
   *
   * @return true when listed, false otherwise
   */
  @SettingsRead(key = "persistByDesignIssues")
  public boolean isPersistByDesignIssues() {
    return persistByDesignIssues;
  }

  /**
   * Set whether the persisted detail lists what the run was asked to leave out entity by entity
   *
   * @param persistByDesignIssues true to list them
   */
  @SettingsWrite(key = "persistByDesignIssues", level = SettingsKeyLevel.RARE, description = "List in the " +
      "diagnostics, one by one, the GTFS entities left out as the settings ask, which on a large feed run to " +
      "millions; their totals are written either way")
  public void setPersistByDesignIssues(boolean persistByDesignIssues) {
    this.persistByDesignIssues = persistByDesignIssues;
  }

  /**
   * How many occurrences of each issue are kept, bounding what an issue affecting millions of entities costs in memory
   * while still allowing a feed to be examined in full when that is what is wanted
   *
   * @return the limit, {@link LogCollator#UNLIMITED_RETENTION} for every occurrence
   */
  @SettingsRead(key = "diagnosticsRetentionLimit")
  public int getDiagnosticsRetentionLimit() {
    return diagnosticsRetentionLimit;
  }

  /**
   * Set how many occurrences of each issue are kept
   *
   * @param diagnosticsRetentionLimit to use, {@link LogCollator#UNLIMITED_RETENTION} to keep every occurrence
   */
  @SettingsWrite(key = "diagnosticsRetentionLimit", level = SettingsKeyLevel.RARE, description = "How many " +
      "occurrences of each issue are kept for the diagnostics, -1 for all")
  public void setDiagnosticsRetentionLimit(int diagnosticsRetentionLimit) {
    this.diagnosticsRetentionLimit = diagnosticsRetentionLimit;
  }

  /**
   * How many entity ids each reported issue lists in the log, the remainder being available in the persisted detail
   *
   * @return the sample size
   */
  @SettingsRead(key = "diagnosticsSampleSize")
  public int getDiagnosticsSampleSize() {
    return diagnosticsSampleSize;
  }

  /**
   * Set how many entity ids each reported issue lists in the log
   *
   * @param diagnosticsSampleSize to use
   */
  @SettingsWrite(key = "diagnosticsSampleSize", level = SettingsKeyLevel.RARE, description = "How many GTFS ids each " +
      "issue lists in the log, the rest being in the diagnostics")
  public void setDiagnosticsSampleSize(int diagnosticsSampleSize) {
    this.diagnosticsSampleSize = diagnosticsSampleSize;
  }

  /**
   * Put back every key at its default, besides what the reader base puts back: every route type the route type choice
   * maps is read again. The route type choice stays, as only a constructor sets it and the mapping is made for it
   */
  @Override
  public void reset() {
    super.reset();
    this.countryName = DEFAULT_COUNTRY_NAME;
    this.boundingArea = null;
    this.maxFerryDistanceOutsideBoundingAreaMeters = DEFAULT_MAX_FERRY_DISTANCE_OUTSIDE_BOUNDING_AREA_METERS;
    this.activatedGtfsModes.clear();
    this.activatedGtfsModes.addAll(defaultModeMappings.keySet());
    this.persistDiagnostics = DEFAULT_PERSIST_DIAGNOSTICS;
    this.diagnosticsOutputDirectory = null;
    this.persistByDesignIssues = DEFAULT_PERSIST_BY_DESIGN_ISSUES;
    this.diagnosticsRetentionLimit = DEFAULT_DIAGNOSTICS_RETENTION_LIMIT;
    this.diagnosticsSampleSize = DEFAULT_DIAGNOSTICS_SAMPLE_SIZE;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void logSettings(int level) {
    super.logSettings(level);
    LOGGER.info(LoggingUtils.settingsValue("Country", getCountryName(), level));
    LOGGER.info(LoggingUtils.settingsValue("Bounding area defined", getBoundingArea() != null, level));
    LOGGER.info(LoggingUtils.settingsValue("Ferry distance outside the bounding area (m)",
        String.format("%.1f", getMaxFerryDistanceOutsideBoundingAreaMeters()), level));
    LOGGER.info(LoggingUtils.settingsValue("Route type choice", getRouteTypeChoice(), level));
    LOGGER.info(LoggingUtils.settingsSection("GTFS mode mappings", level));
    for (var entry : defaultModeMappings.entrySet()) {
      if (activatedGtfsModes.contains(entry.getKey())) {
        LOGGER.info(LoggingUtils.settingsMapping(
            String.format("[ACTIVATED] %s", entry.getKey()),
            entry.getValue().stream().map(Object::toString).collect(Collectors.joining(",")),
            level + 1));
      } else {
        LOGGER.info(LoggingUtils.settingsEntry(String.format("[DEACTIVATED] %s", entry.getKey()), level + 1));
      }
    }
    LOGGER.info(LoggingUtils.settingsValue(
        "Diagnostics entity id samples per issue", getDiagnosticsSampleSize(), level));
    LOGGER.info(LoggingUtils.settingsValue("Diagnostics occurrences retained per issue",
        getDiagnosticsRetentionLimit() == LogCollator.UNLIMITED_RETENTION ?
            "all" : String.valueOf(getDiagnosticsRetentionLimit()), level));
    if (isPersistDiagnostics()) {
      LOGGER.info(LoggingUtils.settingsValue("Persist diagnostics to", getDiagnosticsOutputDirectoryOrDefault(),
          level));
      LOGGER.info(LoggingUtils.settingsValue("Persist by design issues", isPersistByDesignIssues(), level));
    } else {
      LOGGER.info(LoggingUtils.settingsValue("Persist diagnostics", false, level));
    }
  }
}
