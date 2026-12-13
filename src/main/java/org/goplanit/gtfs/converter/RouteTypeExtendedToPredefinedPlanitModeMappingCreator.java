package org.goplanit.gtfs.converter;

import org.goplanit.gtfs.enums.RouteType;
import org.goplanit.utils.mode.PredefinedModeType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maps each eligible GTFS extended route type to a PLANit mode, so the memory model's modes are user configurable yet
 * linked to the original format. When the reader is used with a network writer to convert one network to the other,
 * the PLANit modes mapped here must also be mapped by the writer to the output format, so modes are mapped correctly.
 * <p>
 * Many feeds, Sydney's among them, give their routes Google's extended route types rather than the original ones: a
 * Sydney bus route is a bus service, 700, and Sydney Metro a metro service, 401. Mapping them reads such a feed with
 * its modes told apart, a metro service onto subway track rather than left out. The first mode of a route type is its
 * primary one, the others modes whose stops it may use when its primary mode has none.
 * </p>
 * <p>
 * The default extended mapping is below, Google's extended route types; the original route types are mapped besides,
 * see {@link RouteTypeOriginalToPlanitModeMappingCreator}. A route type no PLANit mode carries is not mapped, so it is
 * not read.
 * </p>
 * <ul>
 *   <li>100-117, 400, 403, 404, 1503 - railway, urban railway and rail taxi services to train</li>
 *   <li>200-209, 700-716, 800 - coach, bus and trolleybus services to bus</li>
 *   <li>401, 402 - metro and underground services to subway</li>
 *   <li>405, 1400 - monorail and funicular services to tram, as their original route types</li>
 *   <li>900-906 - tram services to tram, then light rail</li>
 *   <li>1000, 1200, 1502 - water transport, ferry and water taxi services to ferry</li>
 *   <li>1100, 1300, 1500, 1501, 1504-1507, 1700, 1702 - air, aerial lift, taxi, miscellaneous and horse-drawn carriage
 *   services to none</li>
 * </ul>
 *
 */
public class RouteTypeExtendedToPredefinedPlanitModeMappingCreator extends RouteTypeToPlanitModeMappingCreator {

  /** Default constructor */
  public RouteTypeExtendedToPredefinedPlanitModeMappingCreator(){
  }

  /**
   * Add the mapping of the extended route types to the mappings given
   *
   * @param mappings to add to, the PLANit modes of each route type, the primary one first
   */
  public static void execute(Map<RouteType, List<PredefinedModeType>> mappings) {
    // allow multi mapping where first entry is preferred and second, third, etc. are fallbacks indicating
    // the mode is considered compatible with stops/infrastructure servicing the secondary modes as well in case no
    // matches can be found based on primary match
    Map<RouteType, List<PredefinedModeType>> gtfs2PlanitModeMappings = new HashMap<>();
    {
      /* train types */
      var trainTypes = RouteType.getInValueRange((short)100,(short)117);
      trainTypes.add(RouteType.of((short)400));
      trainTypes.addAll(RouteType.getInValueRange((short)403,(short)404));
      trainTypes.add(RouteType.of((short)1503));
      trainTypes.forEach(
          gtfsModeType -> gtfs2PlanitModeMappings.put(gtfsModeType, List.of(PredefinedModeType.TRAIN)));

      /* bus types */
      var busTypes = RouteType.getInValueRange((short)200,(short)209);
      busTypes.addAll(RouteType.getInValueRange((short)700,(short)716));
      busTypes.add(RouteType.of((short)800));
      busTypes.forEach( gtfsModeType -> gtfs2PlanitModeMappings.put(gtfsModeType, List.of(PredefinedModeType.BUS)));

      /* subway/metro types */
      var subwayMetroTypes = RouteType.getInValueRange((short)401,(short)402);
      subwayMetroTypes.forEach(
          gtfsModeType -> gtfs2PlanitModeMappings.put(gtfsModeType, List.of(PredefinedModeType.SUBWAY)));

      /* monorail and funicular types, to tram as their original route types */
      var monorailFunicularTypes = Set.of(RouteType.MONORAIL, RouteType.FUNICULAR_SERVICE);
      monorailFunicularTypes.forEach(
          gtfsModeType -> gtfs2PlanitModeMappings.put(gtfsModeType, List.of(PredefinedModeType.TRAM)));

      /* lightrail/tram types */
      var tramLightRailTypes = RouteType.getInValueRange((short)900,(short)906);
      tramLightRailTypes.forEach(gtfsModeType -> gtfs2PlanitModeMappings.put(
          gtfsModeType, List.of(PredefinedModeType.TRAM, PredefinedModeType.LIGHTRAIL)));

      /* ferry/water types */
      var ferryWaterTypes =
          Set.of(RouteType.WATER_TAXI_SERVICE, RouteType.WATER_TRANSPORT_SERVICE, RouteType.FERRY_SERVICE);
      ferryWaterTypes.forEach(
          gtfsModeType -> gtfs2PlanitModeMappings.put(gtfsModeType, List.of(PredefinedModeType.FERRY)));
    }
    gtfs2PlanitModeMappings.forEach((routeType, modes) -> addMapping(mappings, routeType, modes));
  }
}
