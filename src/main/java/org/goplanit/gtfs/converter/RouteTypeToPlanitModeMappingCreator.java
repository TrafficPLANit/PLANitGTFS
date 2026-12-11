package org.goplanit.gtfs.converter;

import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.gtfs.enums.RouteTypeChoice;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.mode.PredefinedModeType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Base class to convert route types to PLANit modes.
 * <p>
 * It gives the default mapping of a route type choice, made by the creators extending it, so the settings of every
 * GTFS reader are made with the same mapping for the same choice.
 * </p>
 */
abstract class RouteTypeToPlanitModeMappingCreator {

  /**
   * Add the PLANit modes of a route type, the first its primary mode, the others modes whose stops it may use when its
   * primary mode has none, such as a tram using light rail stops; a mode it has already is left as it is
   *
   * @param mappings to add to
   * @param routeType to map
   * @param modes to map it to, in order
   */
  protected static void addMapping(
      Map<RouteType, List<PredefinedModeType>> mappings, RouteType routeType, List<PredefinedModeType> modes) {
    var mapped = mappings.computeIfAbsent(routeType, type -> new ArrayList<>(1));
    modes.stream().filter(mode -> !mapped.contains(mode)).forEach(mapped::add);
  }

  /**
   * The default mapping of a route type choice: each route type the choice maps, with its PLANit modes, the original
   * route types for either choice and the extended ones too for the extended choice
   *
   * @param routeTypeChoice to map the route types of
   * @return the PLANit modes of each route type, the primary one first, unmodifiable
   */
  public static Map<RouteType, List<PredefinedModeType>> createDefaultMappings(RouteTypeChoice routeTypeChoice) {
    var mappings = new TreeMap<RouteType, List<PredefinedModeType>>();
    switch (routeTypeChoice) {
    case EXTENDED:
      RouteTypeExtendedToPredefinedPlanitModeMappingCreator.execute(mappings);
      /* the extended choice maps the original route types too */
    case ORIGINAL:
      RouteTypeOriginalToPlanitModeMappingCreator.execute(mappings);
      break;
    default:
      throw new PlanItRunTimeException("Unsupported GTFS route type choice %s", routeTypeChoice);
    }
    mappings.replaceAll((routeType, modes) -> List.copyOf(modes));
    return Collections.unmodifiableMap(mappings);
  }
}
