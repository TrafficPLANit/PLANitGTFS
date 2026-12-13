package org.goplanit.gtfs.converter.service;

import org.goplanit.utils.containers.RawValueUtils;
import org.goplanit.utils.settings.SettingsValueConverter;

import java.util.LinkedHashMap;
import java.util.Set;

/**
 * Reads and writes the names GTFS routes are given by in settings files, a short name, a long name or both
 * <p>
 * For example, the services settings take
 * </p>
 * <pre>
 * gtfsRoutesExcluded:
 *   - {shortName: "431", longName: City Martin Place to Glebe Point}
 *   - {longName: "Melbourne - Echuca/Moama Via Bendigo or Heathcote"}
 * </pre>
 * <p>
 * Each name is labelled, so a user gives it as the feed has it, a long name holding a comma included. A name left out
 * matches any (see {@link GtfsRouteNames}); an entry with neither name, or with any other field, is refused
 * </p>
 *
 * @author markr
 */
public final class GtfsRouteNamesSettingsConverter implements SettingsValueConverter<GtfsRouteNames> {

  /** the field of the short name */
  private static final String SHORT_NAME = "shortName";

  /** the field of the long name */
  private static final String LONG_NAME = "longName";

  /** the fields route names are given by, each optional, at least one given */
  private static final Set<String> FIELDS = Set.of(SHORT_NAME, LONG_NAME);

  /** what route names are called in the messages refusing them */
  private static final String ROUTE_NAMES = "A GTFS route";

  /** Default constructor */
  public GtfsRouteNamesSettingsConverter(){
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public Class<GtfsRouteNames> getValueType() {
    return GtfsRouteNames.class;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public GtfsRouteNames fromRawValue(Object rawValue) {
    var fields = RawValueUtils.asTextFields(rawValue, Set.of(), FIELDS, ROUTE_NAMES);
    return GtfsRouteNames.of(fields.get(SHORT_NAME), fields.get(LONG_NAME));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public Object toRawValue(GtfsRouteNames routeNames) {
    var fields = new LinkedHashMap<String, Object>();
    if (routeNames.getShortName() != null) {
      fields.put(SHORT_NAME, routeNames.getShortName());
    }
    if (routeNames.getLongName() != null) {
      fields.put(LONG_NAME, routeNames.getLongName());
    }
    return fields;
  }
}
