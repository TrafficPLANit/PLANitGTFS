package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.converter.ConverterReaderSettings;
import org.goplanit.cost.physical.PhysicalCost;
import org.goplanit.gtfs.converter.GtfsReaderSettingsSchema;
import org.goplanit.gtfs.converter.GtfsReaderYamlKeyedSettings;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.exceptions.ProblemsRunTimeException;
import org.goplanit.utils.misc.LogCollator;
import org.goplanit.utils.misc.LoggingUtils;
import org.goplanit.utils.misc.UrlUtils;
import org.goplanit.utils.settings.SettingsSchema;
import org.goplanit.utils.settings.SettingsSource;
import org.goplanit.utils.settings.SettingsYamlLoader;
import org.goplanit.utils.settings.YamlWriteSettingsSupport;
import org.goplanit.utils.settings.annotations.CoveredBySettingsKey;
import org.goplanit.utils.settings.annotations.NestedSettingsKey;
import org.goplanit.utils.settings.annotations.SettingsHeader;
import org.goplanit.utils.settings.annotations.SettingsKeyLevel;
import org.goplanit.utils.settings.annotations.SettingsRead;
import org.goplanit.utils.settings.annotations.SettingsSection;
import org.goplanit.utils.settings.annotations.SettingsTopLevelValue;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Polygon;

import java.net.URL;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.util.List;
import java.util.logging.Logger;

/**
 * Settings of GtfsIntermodalReader, holding the settings of its services reader and of its stops reader
 * <p>
 * Their settings file gives, at its top level, the route type choice, which both are made with, and the keys both
 * share, such as the feed, applied to both, and in its section {@code intermodal} the services and the stops settings
 * of their own: a settings file, the keys of their section, or a list of both stacked in order, such as
 * </p>
 * <pre>
 * planitGtfsReaderSettings: 1
 * routeTypeChoice: EXTENDED
 * inputSource: sydney_gtfs.zip
 * intermodal:
 *   services:
 *     dayOfWeek: MONDAY
 *   zoning: stops.yaml
 * </pre>
 * <p>
 * A named file is applied as it would be on its own. The stops settings share the route types of the services
 * settings. The setters here change a key both hold in both at once
 * </p>
 *
 * @author markr
 *
 */
@SettingsHeader(key = "planitGtfsReaderSettings", version = 1)
@SettingsSection(key = "intermodal", level = SettingsKeyLevel.STANDARD,
    description = "The settings of the services and stops readers, each a settings file relative to this file, "
        + "its keys, or a list of both")
public class GtfsIntermodalReaderSettings implements ConverterReaderSettings, YamlWriteSettingsSupport {

  private static final Logger LOGGER = Logger.getLogger(GtfsIntermodalReaderSettings.class.getCanonicalName());

  private final String stopToStopPathSearchPhysicalCostApproach = DEFAULT_STOP_TO_STOP_COST_APPROACH;

  /** the services settings to use */
  protected final GtfsServicesReaderSettings servicesReaderSettings;

  /** the zoning settings to use */
  protected final GtfsZoningReaderSettings zoningSettings;

  /** default search for cheapest paths is based on free flow approach */
  public static final String DEFAULT_STOP_TO_STOP_COST_APPROACH = PhysicalCost.FREEFLOW;

  /**
   * Intermodal reader settings made from settings files, such as
   * <pre>
   * planitGtfsReaderSettings: 1
   * country: Australia
   * inputSource: sydney.zip
   * intermodal:
   *   services:
   *     dayOfWeek: THURSDAY
   * </pre>
   * <p>
   * The sources apply in order, a later one winning for a replacing key.
   * </p>
   *
   * @param sources in the order they apply
   * @return the settings
   * @throws ProblemsRunTimeException holding every problem found in the sources
   */
  public static GtfsIntermodalReaderSettings createFromYaml(List<SettingsSource> sources) {
    return new SettingsYamlLoader(GtfsReaderSettingsSchema.SCHEMA, sources).create(GtfsIntermodalReaderSettings.class);
  }

  /** Constructor without a country, the extended route types mapped, the input source and other settings to be
   * populated afterwards */
  public GtfsIntermodalReaderSettings() {
    this(GtfsReaderYamlKeyedSettings.DEFAULT_ROUTE_TYPE_CHOICE);
  }

  /** Constructor with the route types mapped by the choice given, the input source and other settings to be populated
   * afterwards
   *
   * @param routeTypeChoice to apply
   */
  public GtfsIntermodalReaderSettings(
      @SettingsTopLevelValue(key = GtfsReaderYamlKeyedSettings.ROUTE_TYPE_CHOICE_KEY,
          description = GtfsReaderYamlKeyedSettings.ROUTE_TYPE_CHOICE_DESCRIPTION)
      RouteTypeChoice routeTypeChoice) {
    this((URL) null, GtfsReaderYamlKeyedSettings.DEFAULT_COUNTRY_NAME, null, routeTypeChoice);
  }

  /** Constructor with user defined source locale and EXTENDED RouteTypeChoice applied, the input source and other
   * settings to be populated afterwards
   *
   * @param countryName to base source locale on
   */
  public GtfsIntermodalReaderSettings(String countryName) {
    this((URL) null, countryName, null, GtfsReaderYamlKeyedSettings.DEFAULT_ROUTE_TYPE_CHOICE);
  }

  /** Constructor with user defined source locale
   *
   * @param inputSource to use
   * @param countryName to base source locale on
   * @param routeTypeChoice to apply
   */
  public GtfsIntermodalReaderSettings(String inputSource, String countryName, RouteTypeChoice routeTypeChoice) {
    this.servicesReaderSettings = new GtfsServicesReaderSettings(inputSource, countryName, routeTypeChoice);
    this.zoningSettings = new GtfsZoningReaderSettings(servicesReaderSettings);
  }

  /** Constructor with user defined source locale
   *
   * @param inputSource to use
   * @param countryName to base source locale on
   * @param dayOfWeek to filter on
   * @param routeTypeChoice to apply
   */
  public GtfsIntermodalReaderSettings(
          String inputSource, String countryName, DayOfWeek dayOfWeek, RouteTypeChoice routeTypeChoice) {
    this(inputSource==null ? null : UrlUtils.createFromLocalAbsoluteOrRelativePath(Path.of(inputSource)),
        countryName,
        dayOfWeek,
        routeTypeChoice);
  }

  /** Constructor with user defined source locale
   *
   * @param inputSource to use
   * @param countryName to base source locale on
   * @param dayOfWeek to filter on
   * @param routeTypeChoice to apply
   */
  public GtfsIntermodalReaderSettings(
          URL inputSource, String countryName, DayOfWeek dayOfWeek, RouteTypeChoice routeTypeChoice) {
    this.servicesReaderSettings = new GtfsServicesReaderSettings(inputSource, countryName, dayOfWeek, routeTypeChoice);
    this.zoningSettings = new GtfsZoningReaderSettings(servicesReaderSettings);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void reset() {
    getServiceSettings().reset();
    getZoningSettings().reset();
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void logSettings(int level) {
    LOGGER.info(LoggingUtils.settingsHeader("GTFS Intermodal Reader Settings"));
    getServiceSettings().logSettings(level+1);
    getZoningSettings().logSettings(level+1);
  }

  /**
   * {@inheritDoc}
   *
   * @return the schema of every GTFS reader settings source, whose section {@code intermodal} these settings fill
   */
  @Override
  public SettingsSchema getSettingsSchema() {
    return GtfsReaderSettingsSchema.SCHEMA;
  }

  /**
   * Boundary to restrict parsing to, applied to both the services and the stop stage so that what is in scope is the
   * same question in either
   *
   * @param boundingPolygon to apply
   */
  @CoveredBySettingsKey("boundingArea")
  public void setBoundingArea(final Polygon boundingPolygon){
    getServiceSettings().setBoundingArea(boundingPolygon);
    getZoningSettings().setBoundingArea(boundingPolygon);
  }

  /**
   * Boundary to restrict parsing to, applied to both the services and the stop stage
   *
   * @param boundingEnvelope to apply
   */
  @CoveredBySettingsKey("boundingArea")
  public void setBoundingArea(final Envelope boundingEnvelope){
    getServiceSettings().setBoundingArea(boundingEnvelope);
    getZoningSettings().setBoundingArea(boundingEnvelope);
  }

  /**
   * The boundingPolygon configured by the user
   *
   * @return boundingPolygon
   */
  public Polygon getBoundingArea(){
    return getServiceSettings().getBoundingArea();
  }

  /** Verify whether a bounding area was configured by the user
   *
   * @return true when set, false otherwise
   */
  public boolean hasBoundingBoundary() {
    return getServiceSettings().hasBoundingBoundary();
  }

  /** Get the maximum distance outside the bounding area PLANit will still include ferry routes
   *
   * @return distance set
   */
  public double getMaxFerryDistanceOutsideBoundingAreaMeters() {
    return getServiceSettings().getMaxFerryDistanceOutsideBoundingAreaMeters();
  }

  /** Set the maximum distance outside the bounding area PLANit will still include ferry routes, applied to both the
   * services and the stop stage
   *
   * @param distanceMeters distance to use
   */
  @CoveredBySettingsKey("maxFerryDistanceOutsideBoundingAreaMeters")
  public void setMaxFerryDistanceOutsideBoundingAreaMeters(double distanceMeters) {
    getServiceSettings().setMaxFerryDistanceOutsideBoundingAreaMeters(distanceMeters);
    getZoningSettings().setMaxFerryDistanceOutsideBoundingAreaMeters(distanceMeters);
  }

  /** Verify whether the per entity detail behind the logged summary is written to disk
   *
   * @return true when persisted, false otherwise
   */
  public boolean isPersistDiagnostics() {
    return getServiceSettings().isPersistDiagnostics();
  }

  /** Set whether to write the per entity detail behind the logged summary to disk
   *
   * @param persistDiagnostics to set
   */
  @CoveredBySettingsKey("persistDiagnostics")
  public void setPersistDiagnostics(boolean persistDiagnostics) {
    getServiceSettings().setPersistDiagnostics(persistDiagnostics);
    getZoningSettings().setPersistDiagnostics(persistDiagnostics);
  }

  /** Verify whether the persisted detail lists what the run was asked to leave out entity by entity, those being
   * expected rather than a shortcoming and running to millions of entries on a sizeable feed, while their totals are
   * reported either way
   *
   * @return true when listed, false otherwise
   */
  public boolean isPersistByDesignIssues() {
    return getServiceSettings().isPersistByDesignIssues();
  }

  /** Set whether the persisted detail lists what the run was asked to leave out entity by entity
   *
   * @param persistByDesignIssues to set
   */
  @CoveredBySettingsKey("persistByDesignIssues")
  public void setPersistByDesignIssues(boolean persistByDesignIssues) {
    getServiceSettings().setPersistByDesignIssues(persistByDesignIssues);
    getZoningSettings().setPersistByDesignIssues(persistByDesignIssues);
  }

  /** The directory the diagnostics are written to
   *
   * @return output directory
   */
  public String getDiagnosticsOutputDirectory() {
    return getServiceSettings().getDiagnosticsOutputDirectory();
  }

  /** The directory the diagnostics are written to: the one given, else {@code gtfs_diagnostics} in the working folder
   *
   * @return output directory
   */
  public String getDiagnosticsOutputDirectoryOrDefault() {
    return getServiceSettings().getDiagnosticsOutputDirectoryOrDefault();
  }

  /** Set the directory the diagnostics are written to
   *
   * @param diagnosticsOutputDirectory to use
   */
  @CoveredBySettingsKey("diagnosticsOutputDirectory")
  public void setDiagnosticsOutputDirectory(String diagnosticsOutputDirectory) {
    getServiceSettings().setDiagnosticsOutputDirectory(diagnosticsOutputDirectory);
    getZoningSettings().setDiagnosticsOutputDirectory(diagnosticsOutputDirectory);
  }

  /** How many occurrences of each issue are kept, bounding what an issue affecting millions of entities costs in
   * memory while still allowing a feed to be examined in full when that is what is wanted
   *
   * @return retention limit
   */
  public int getDiagnosticsRetentionLimit() {
    return getServiceSettings().getDiagnosticsRetentionLimit();
  }

  /** Set how many occurrences of each issue are kept
   *
   * @param diagnosticsRetentionLimit to use, {@link LogCollator#UNLIMITED_RETENTION} to keep every occurrence
   */
  @CoveredBySettingsKey("diagnosticsRetentionLimit")
  public void setDiagnosticsRetentionLimit(int diagnosticsRetentionLimit) {
    getServiceSettings().setDiagnosticsRetentionLimit(diagnosticsRetentionLimit);
    getZoningSettings().setDiagnosticsRetentionLimit(diagnosticsRetentionLimit);
  }

  /** How many entity ids each reported issue lists in the log, the remainder being available in the persisted detail
   *
   * @return sample size
   */
  public int getDiagnosticsSampleSize() {
    return getServiceSettings().getDiagnosticsSampleSize();
  }

  /** Set how many entity ids each reported issue lists in the log
   *
   * @param diagnosticsSampleSize to use
   */
  @CoveredBySettingsKey("diagnosticsSampleSize")
  public void setDiagnosticsSampleSize(int diagnosticsSampleSize) {
    getServiceSettings().setDiagnosticsSampleSize(diagnosticsSampleSize);
    getZoningSettings().setDiagnosticsSampleSize(diagnosticsSampleSize);
  }

  /** provide access to the service reader settings, filled from the files the key {@code services} names
   * @return network reader settings
   */
  @NestedSettingsKey(key = "services", level = SettingsKeyLevel.STANDARD,
      description = "The settings of the services reader: a settings file relative to this file, "
          + "its keys, or a list of both")
  public GtfsServicesReaderSettings getServiceSettings() {
    return servicesReaderSettings;
  }

  /** provide access to the zoning reader settings, filled from the files the key {@code zoning} names
   * @return zoning reader settings
   */
  @NestedSettingsKey(key = "zoning", level = SettingsKeyLevel.STANDARD,
      description = "The settings of the stops reader: a settings file relative to this file, "
          + "its keys, or a list of both")
  public GtfsZoningReaderSettings getZoningSettings() {
    return zoningSettings;
  }

  /**
   * Which route types are mapped to PLANit modes, which these settings are made with and their services settings hold,
   * written at the top level of the intermodal file
   *
   * @return the route type choice
   */
  @SettingsRead(key = GtfsReaderYamlKeyedSettings.ROUTE_TYPE_CHOICE_KEY)
  public RouteTypeChoice getRouteTypeChoice() {
    return servicesReaderSettings.getRouteTypeChoice();
  }

  /**
   * The country of the feed, as held by the services settings
   *
   * @return the country name
   */
  public String getCountryName() {
    return servicesReaderSettings.getCountryName();
  }

  /** Set the country of the feed, applied to both the services and the stop stage
   *
   * @param countryName its full English name, such as Australia
   */
  @CoveredBySettingsKey("country")
  public void setCountryName(String countryName) {
    getServiceSettings().setCountryName(countryName);
    getZoningSettings().setCountryName(countryName);
  }

  /**
   * The input source of the GTFS feed, as held by the services settings
   *
   * @return the input source
   */
  public URL getInputSource() {
    return servicesReaderSettings.getInputSource();
  }

  /** Set the input file to use, which is internally converted into a URL
   *
   * @param inputFile to use
   */
  @CoveredBySettingsKey("inputSource")
  public void setInputFile(final String inputFile) {
    try{
      var urlInputSource = UrlUtils.createFromLocalAbsoluteOrRelativePath(inputFile);
      getServiceSettings().setInputSource(urlInputSource);
      getZoningSettings().setInputSource(urlInputSource);
    }catch(Exception e) {
      throw new PlanItRunTimeException("Unable to extract URL from input file location %s",inputFile);
    }
  }

  /** The methodology used to find the paths between stops by means of its full canonical class name which is
   * assumed to be supported by PLANit as a valid cost generating method.
   *
   * @return stopToStopPathSearchPhysicalCostApproach*/
  public String getStopToStopPathSearchPhysicalCostApproach() {
    return stopToStopPathSearchPhysicalCostApproach;
  }

}
