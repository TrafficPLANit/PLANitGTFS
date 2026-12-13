package org.goplanit.gtfs.converter;

import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.utils.mode.PredefinedModeType;

import java.util.List;
import java.util.Map;

/**
 * Maps each GTFS default route type to a PLANit mode, so the memory model's modes are user configurable yet linked to
 * the original format. When the reader is used with a network writer to convert one network to the other, the PLANit
 * modes mapped here must also be mapped by the writer to the output format, so modes are mapped correctly.
 * <p>
 * A feed gives each route a route type, a number saying what runs on it, and a run reads the services of the route
 * types mapped here, each onto the PLANit mode whose track and stops it uses. The first mode of a route type is its
 * primary one, the others modes whose stops it may use when its primary mode has none: a tram route, type 0, takes
 * light rail stops first and tram stops when there are none. The settings start from this mapping and may leave route
 * types out, but never read one it leaves without a mode.
 * </p>
 * <p>
 * The default mapping is below, the route types of the GTFS reference. A route type no PLANit mode carries is not
 * mapped, so it is not read.
 * </p>
 * <ul>
 * <li>TRAM_LIGHTRAIL (0) to light rail, then tram</li>
 * <li>SUBWAY_METRO (1) to subway</li>
 * <li>RAIL (2) to train</li>
 * <li>BUS (3) and TROLLEY_BUS (11) to bus</li>
 * <li>FERRY (4) to ferry</li>
 * <li>CABLE_TRAM (5), FUNICULAR (7) and MONO_RAIL (12) to tram, the mode networks read from OpenStreetMap give
 * funicular and monorail railways, so their services find that track; PLANit has no mode of their own</li>
 * <li>AERIAL (6) to none</li>
 * </ul>
 *
 */
public class RouteTypeOriginalToPlanitModeMappingCreator extends RouteTypeToPlanitModeMappingCreator {

  /** Default constructor */
  public RouteTypeOriginalToPlanitModeMappingCreator(){
  }

  /**
   * Add the mapping of the original route types to the mappings given
   *
   * @param mappings to add to, the PLANit modes of each route type, the primary one first
   */
  public static void execute(Map<RouteType, List<PredefinedModeType>> mappings) {
    addMapping(mappings, RouteType.TRAM_LIGHTRAIL, List.of(PredefinedModeType.LIGHTRAIL, PredefinedModeType.TRAM));
    addMapping(mappings, RouteType.SUBWAY_METRO, List.of(PredefinedModeType.SUBWAY));
    addMapping(mappings, RouteType.RAIL, List.of(PredefinedModeType.TRAIN));
    addMapping(mappings, RouteType.BUS, List.of(PredefinedModeType.BUS));
    addMapping(mappings, RouteType.TROLLEY_BUS, List.of(PredefinedModeType.BUS));
    addMapping(mappings, RouteType.FERRY, List.of(PredefinedModeType.FERRY));
    addMapping(mappings, RouteType.CABLE_TRAM, List.of(PredefinedModeType.TRAM));
    addMapping(mappings, RouteType.FUNICULAR, List.of(PredefinedModeType.TRAM));
    addMapping(mappings, RouteType.MONO_RAIL, List.of(PredefinedModeType.TRAM));
  }
}
