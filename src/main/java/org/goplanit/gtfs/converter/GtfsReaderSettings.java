package org.goplanit.gtfs.converter;

import org.goplanit.converter.ConverterReaderSettings;
import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.geo.PlanitJtsUtils;
import org.goplanit.utils.misc.UrlUtils;
import org.goplanit.utils.mode.PredefinedModeType;
import org.goplanit.utils.settings.SettingsSchema;
import org.goplanit.utils.settings.YamlWriteSettingsSupport;
import org.goplanit.utils.settings.annotations.CoveredBySettingsKey;
import org.locationtech.jts.geom.Envelope;

import java.net.URL;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Settings every GTFS reader takes: the feed, the country, the area, the route types read and the diagnostics, with
 * the PLANit modes each route type is mapped to
 * <p>
 * The settings of the services and the stops readers extend them, so these are given the same way for both. Their keys
 * are on {@link GtfsReaderYamlKeyedSettings}; this class adds what code needs on top: the questions the readers ask of
 * the mapping, and conveniences setting a key from what code has at hand. The mapping is the one the route type choice
 * gives ({@link RouteTypeToPlanitModeMappingCreator#createDefaultMappings(RouteTypeChoice)}), the same for the services
 * and the stops settings, which share it.
 * </p>
 *
 * @author markr
 */
public abstract class GtfsReaderSettings extends GtfsReaderYamlKeyedSettings
    implements ConverterReaderSettings, YamlWriteSettingsSupport {

  /** the PLANit modes of each route type the route type choice maps, the primary one first, unmodifiable */
  private final Map<RouteType, List<PredefinedModeType>> defaultModeMappings;

  /**
   * Constructor
   *
   * @param inputSource to use, null when not known yet
   * @param countryName of the feed
   * @param routeTypeChoice which route types are mapped to PLANit modes
   * @param defaultModeMappings the mapping of the route type choice
   */
  private GtfsReaderSettings(URL inputSource, String countryName, RouteTypeChoice routeTypeChoice,
      Map<RouteType, List<PredefinedModeType>> defaultModeMappings) {
    super(inputSource, countryName, routeTypeChoice, defaultModeMappings);
    this.defaultModeMappings = defaultModeMappings;
  }

  /**
   * Constructor
   *
   * @param inputSource to use, null when not known yet
   * @param countryName of the feed
   * @param routeTypeChoice which route types are mapped to PLANit modes
   */
  protected GtfsReaderSettings(URL inputSource, String countryName, RouteTypeChoice routeTypeChoice) {
    this(inputSource, countryName, routeTypeChoice,
        RouteTypeToPlanitModeMappingCreator.createDefaultMappings(routeTypeChoice));
  }

  /**
   * Constructor sharing the route type choice, the mapping and the route types read of other settings, so changing the
   * route types of either changes both, with their input source and country
   *
   * @param other to share the route types of
   */
  protected GtfsReaderSettings(GtfsReaderSettings other) {
    super(other);
    this.defaultModeMappings = other.defaultModeMappings;
  }

  /**
   * Set the input file to use, a URL, a path or a resource as text
   *
   * @param inputFile to use
   * @throws PlanItRunTimeException when no URL can be made of it
   */
  @CoveredBySettingsKey("inputSource")
  public void setInputFile(final String inputFile) {
    try {
      setInputSource(UrlUtils.createFrom(inputFile));
    }catch (Exception e) {
      throw new PlanItRunTimeException("Unable to extract URL from input source %s", inputFile);
    }
  }

  /**
   * Set the area to read as a box
   *
   * @param boundingEnvelope the box, in degrees of longitude and latitude
   */
  @CoveredBySettingsKey("boundingArea")
  public void setBoundingArea(final Envelope boundingEnvelope) {
    setBoundingArea(PlanitJtsUtils.create2DPolygon(boundingEnvelope));
  }

  /**
   * Whether an area to read is given
   *
   * @return true when given, false otherwise
   */
  public final boolean hasBoundingBoundary() {
    return getBoundingArea() != null;
  }

  /**
   * Set the folder the diagnostics are written to, as text
   *
   * @param diagnosticsOutputDirectory to use, null for none
   */
  @CoveredBySettingsKey("diagnosticsOutputDirectory")
  public void setDiagnosticsOutputDirectory(String diagnosticsOutputDirectory) {
    setDiagnosticsOutputDirectory(diagnosticsOutputDirectory == null ? null : Path.of(diagnosticsOutputDirectory));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getDiagnosticsOutputDirectoryOrDefault() {
    return super.getDiagnosticsOutputDirectoryOrDefault();
  }

  /**
   * Do not read the route types given
   *
   * @param routeTypes not to read
   */
  @CoveredBySettingsKey("routeTypes-")
  public void deactivateGtfsModes(final Collection<RouteType> routeTypes) {
    routeTypes.forEach(this::deactivateGtfsMode);
  }

  /**
   * Whether a route type is read
   *
   * @param routeType to check
   * @return true when read, false otherwise
   */
  public boolean isGtfsModeActivated(RouteType routeType) {
    return getActivatedGtfsModes().contains(routeType);
  }

  /**
   * The PLANit modes the route types read are mapped to, as a new set
   *
   * @return the PLANit predefined modes
   */
  public Set<PredefinedModeType> getActivatedPlanitPredefinedModes() {
    return getActivatedGtfsModes().stream()
        .flatMap(routeType -> defaultModeMappings.getOrDefault(routeType, Collections.emptyList()).stream())
        .filter(Objects::nonNull)
        .collect(Collectors.toSet());
  }

  /**
   * The PLANit modes a route type is mapped to, when it is read
   *
   * @param routeType to find the PLANit modes of
   * @return the PLANit modes, the primary one first, null when the route type is not read
   */
  public List<PredefinedModeType> getActivatedPlanitPredefinedModes(RouteType routeType) {
    if (!isGtfsModeActivated(routeType)) {
      return null;
    }
    return defaultModeMappings.get(routeType);
  }

  /**
   * The route types read that are mapped to a PLANit mode
   *
   * @param planitModeType to find the route types of
   * @return the route types, empty when none
   */
  public List<RouteType> getActivatedGtfsModes(PredefinedModeType planitModeType) {
    return defaultModeMappings.entrySet().stream()
        .filter(entry -> entry.getValue().contains(planitModeType) && isGtfsModeActivated(entry.getKey()))
        .map(Map.Entry::getKey)
        .collect(Collectors.toList());
  }

  /**
   * The route types read that are mapped to a PLANit mode
   *
   * @param predefinedModeType to find the route types of
   * @return the route types
   */
  public Set<RouteType> findGtfsModesFor(PredefinedModeType predefinedModeType) {
    return Set.copyOf(getActivatedGtfsModes(predefinedModeType));
  }

  /**
   * {@inheritDoc}
   *
   * @return the schema of every GTFS reader settings source
   */
  @Override
  public SettingsSchema getSettingsSchema() {
    return GtfsReaderSettingsSchema.SCHEMA;
  }
}
