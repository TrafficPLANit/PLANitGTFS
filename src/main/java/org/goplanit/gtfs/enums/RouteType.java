package org.goplanit.gtfs.enums;

import org.goplanit.utils.enums.EnumOf;
import org.goplanit.utils.enums.EnumValue;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.misc.StringUtils;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Defines the different (unextended) Route Types, i.e., modes:
 * <ul>
 *   <li>TRAM_LIGHTRAIL (0) - Tram, Streetcar, Light rail. Any light rail or street level system within a metropolitan
 *   area.</li>
 *   <li>SUBWAY_METRO (1)   - Subway, Metro. Any underground rail system within a metropolitan area.</li>
 *   <li>RAIL (2)           - Rail. Used for intercity or long-distance travel.</li>
 *   <li>BUS (3)            - Bus. Used for short- and long-distance bus routes.</li>
 *   <li>FERRY (4)          - Ferry. Used for short- and long-distance boat service.</li>
 *   <li>CABLE_TRAM (5)     - Cable tram. Used for street-level rail cars where the cable runs beneath the vehicle,
 *   e.g., cable car in San Francisco.</li>
 *   <li>AERIAL LIFT (6)    - Aerial lift, suspended cable car (e.g., gondola lift, aerial tramway). Cable transport
 *   where cabins, cars, gondolas or open chairs are suspended by means of one or more cables.</li>
 *   <li>FUNICULAR (7)      - Funicular. Any rail system designed for steep inclines.</li>
 *   <li>TROLLEY_BUS (11)   - Trolley bus. Electric buses that draw power from overhead wires using poles.</li>
 *   <li>MONO_RAIL (12)     - Monorail. Railway in which the track consists of a single rail or a beam.</li>
 * </ul>
 *
 * It also contains the extended route types, so a single enum can be used, which is possible as the numbering does
 * not overlap. The extended Route types are:
 *
 * <ul>
 *   <li>100-117, 400-405 - Railway Service types</li>
 *   <li>200-209,700-716,800 	- Bus Service types</li>
 *   <li>900-906 	- Tram Service types</li>
 *   <li>1000,1200 	- Water/Ferry Service types</li>
 *   <li>1100 	- Air Service types</li>
 *   <li>1300,1400 	- Aerial/funicular Service types</li>
 *   <li>1500-1507 	- Taxi Service types</li>
 *   <li>1700 	- Misc Service types</li>
 *   <li>1702 	- Horse-drawn carriage Service types</li>
 * </ul>
 *
 * @author markr
 */
public enum RouteType implements EnumOf<RouteType,Short>, EnumValue<Short> {

  /* default route types */

  /** Tram, streetcar, light rail (0): any light rail or street level system within a metropolitan area */
  TRAM_LIGHTRAIL        ((short) 0),
  /** Subway, metro (1): any underground rail system within a metropolitan area */
  SUBWAY_METRO          ((short)1),
  /** Rail (2): used for intercity or long-distance travel */
  RAIL                  ((short)2),
  /** Bus (3): used for short- and long-distance bus routes */
  BUS                   ((short)3),
  /** Ferry (4): used for short- and long-distance boat service */
  FERRY                 ((short)4),
  /** Cable tram (5): street-level rail cars where the cable runs beneath the vehicle */
  CABLE_TRAM            ((short) 5),
  /** Aerial lift, suspended cable car (6): cabins, cars, gondolas or open chairs suspended by cables */
  AERIAL                ((short)6),
  /** Funicular (7): any rail system designed for steep inclines */
  FUNICULAR             ((short)7),
  /** Trolley bus (11): electric buses that draw power from overhead wires using poles */
  TROLLEY_BUS           ((short)11),
  /** Monorail (12): railway in which the track consists of a single rail or a beam */
  MONO_RAIL             ((short)12),

  /* extended route types */
    /* rail */
  /** Extended route type: railway service (100) */
  RAILWAY_SERVICE         ((short)100),
  /** Extended route type: high speed rail service (101) */
  HIGH_SPEED_RAIL_SERVICE ((short)101),
  /** Extended route type: long distance trains (102) */
  LONG_DISTANCE_TRAINS    ((short)102),
  /** Extended route type: inter regional rail service (103) */
  INTER_REGIONAL_RAIL_SERVICE ((short)103),
  /** Extended route type: car transport rail service (104) */
  CAR_TRANSPORT_RAIL_SERVICE ((short)104),
  /** Extended route type: sleeper rail service (105) */
  SLEEPER_RAIL_SERVICE    ((short)105),
  /** Extended route type: regional rail service (106) */
  REGIONAL_RAIL_SERVICE   ((short)106),
  /** Extended route type: tourist railway service (107) */
  TOURIST_RAILWAY_SERVICE ((short)107),
  /** Extended route type: rail shuttle within complex (108) */
  RAIL_SHUTTLE_IN_COMPLEX ((short)108),
  /** Extended route type: suburban railway (109) */
  SUBURBAN_RAILWAY        ((short)109),
  /** Extended route type: replacement rail service (110) */
  REPLACEMENT_RAIL_SERVICE ((short)110),
  /** Extended route type: special rail service (111) */
  SPECIAL_RAIL_SERVICE    ((short)111),
  /** Extended route type: lorry transport rail service (112) */
  LORRY_TRANSPORT_RAIL_SERVICE ((short)112),
  /** Extended route type: all rail services (113) */
  ALL_RAIL_SERVICES       ((short)113),
  /** Extended route type: cross-country rail service (114) */
  CROSS_COUNTRY_RAIL_SERVICE ((short)114),
  /** Extended route type: vehicle transport rail service (115) */
  VEHICLE_TRANSPORT_RAIL_SERVICE ((short)115),
  /** Extended route type: rack and pinion railway (116) */
  RACK_AND_PINION_RAILWAY ((short)116),
  /** Extended route type: additional rail service (117) */
  ADDITIONAL_RAIL_SERVICE ((short)117),
    /* coach/bus */
  /** Extended route type: coach service (200) */
  COACH_SERVICE	          ((short)	200	),
  /** Extended route type: international coach service (201) */
  INTERNATIONAL_COACH_SERVICE	((short)	201	),
  /** Extended route type: national coach service (202) */
  NATIONAL_COACH_SERVICE	((short)	202	),
  /** Extended route type: shuttle coach service (203) */
  SHUTTLE_COACH_SERVICE	  ((short)	203	),
  /** Extended route type: regional coach service (204) */
  REGIONAL_COACH_SERVICE	((short)	204	),
  /** Extended route type: special coach service (205) */
  SPECIAL_COACH_SERVICE	  ((short)	205	),
  /** Extended route type: sightseeing coach service (206) */
  SIGHTSEEING_COACH_SERVICE	((short)	206	),
  /** Extended route type: tourist coach service (207) */
  TOURIST_COACH_SERVICE	  ((short)	207	),
  /** Extended route type: commuter coach service (208) */
  COMMUTER_COACH_SERVICE	((short)	208	),
  /** Extended route type: all coach services (209) */
  ALL_COACH_SERVICES	  ((short)	209	),
    /* other rail */
  /** Extended route type: urban railway service (400) */
  URBAN_RAILWAY_SERVICE	((short)	400	),
  /** Extended route type: metro service (401) */
  METRO_SERVICE	        ((short)	401	),
  /** Extended route type: underground service (402) */
  UNDERGROUND_SERVICE	((short)	402	),
  /** Extended route type: urban railway service (403) */
  URBAN_RAILWAY_SERVICE_ALT	((short)	403	),
  /** Extended route type: all urban railway services (404) */
  ALL_URBAN_RAILWAY_SERVICES	((short)	404	),
  /** Extended route type: monorail (405) */
  MONORAIL	((short)	405	),
    /* coach/bus continued */
  /** Extended route type: bus service (700) */
  BUS_SERVICE	((short)	700	),
  /** Extended route type: regional bus service (701) */
  REGIONAL_BUS_SERVICE	((short)	701	),
  /** Extended route type: express bus service (702) */
  EXPRESS_BUS_SERVICE	((short)	702	),
  /** Extended route type: stopping bus service (703) */
  STOPPING_BUS_SERVICE	((short)	703	),
  /** Extended route type: local bus service (704) */
  LOCAL_BUS_SERVICE	((short)	704	),
  /** Extended route type: night bus service (705) */
  NIGHT_BUS_SERVICE	((short)	705	),
  /** Extended route type: post bus service (706) */
  POST_BUS_SERVICE	((short)	706	),
  /** Extended route type: special needs bus (707) */
  SPECIAL_NEEDS_BUS	((short)	707	),
  /** Extended route type: mobility bus service (708) */
  MOBILITY_BUS_SERVICE	((short)	708	),
  /** Extended route type: mobility bus for registered disabled (709) */
  MOBILITY_BUS_FOR_REGISTERED_DISABLED	((short)	709	),
  /** Extended route type: sightseeing bus (710) */
  SIGHTSEEING_BUS	((short)	710	),
  /** Extended route type: shuttle bus (711) */
  SHUTTLE_BUS	((short)	711	),
  /** Extended route type: school bus (712) */
  SCHOOL_BUS	((short)	712	),
  /** Extended route type: school and public service bus (713) */
  SCHOOL_AND_PUBLIC_SERVICE_BUS	((short)	713	),
  /** Extended route type: rail replacement bus service (714) */
  RAIL_REPLACEMENT_BUS_SERVICE	((short)	714	),
  /** Extended route type: demand and response bus service (715) */
  DEMAND_AND_RESPONSE_BUS_SERVICE	((short)	715	),
  /** Extended route type: all bus services (716) */
  ALL_BUS_SERVICES	((short)	716	),
  /** Extended route type: trolleybus service (800) */
  TROLLEYBUS_SERVICE	((short)	800	),
    /* tram */
  /** Extended route type: tram service (900) */
  TRAM_SERVICE	((short)	900	),
  /** Extended route type: city tram service (901) */
  CITY_TRAM_SERVICE	((short)	901	),
  /** Extended route type: local tram service (902) */
  LOCAL_TRAM_SERVICE	((short)	902	),
  /** Extended route type: regional tram service (903) */
  REGIONAL_TRAM_SERVICE	((short)	903	),
  /** Extended route type: sightseeing tram service (904) */
  SIGHTSEEING_TRAM_SERVICE	((short)	904	),
  /** Extended route type: shuttle tram service (905) */
  SHUTTLE_TRAM_SERVICE	((short)	905	),
  /** Extended route type: all tram services (906) */
  ALL_TRAM_SERVICES	((short)	906	),
    /* various */
  /** Extended route type: water transport service (1000) */
  WATER_TRANSPORT_SERVICE	((short)	1000	),
  /** Extended route type: air service (1100) */
  AIR_SERVICE	((short)	1100	),
  /** Extended route type: ferry service (1200) */
  FERRY_SERVICE	((short)	1200	),
  /** Extended route type: aerial lift service (1300) */
  AERIAL_LIFT_SERVICE	((short)	1300	),
  /** Extended route type: funicular service (1400) */
  FUNICULAR_SERVICE	((short)	1400	),
    /* taxi */
  /** Extended route type: taxi service (1500) */
  TAXI_SERVICE	((short)	1500	),
  /** Extended route type: communal taxi service (1501) */
  COMMUNAL_TAXI_SERVICE	((short)	1501	),
  /** Extended route type: water taxi service (1502) */
  WATER_TAXI_SERVICE	((short)	1502	),
  /** Extended route type: rail taxi service (1503) */
  RAIL_TAXI_SERVICE	((short)	1503	),
  /** Extended route type: bike taxi service (1504) */
  BIKE_TAXI_SERVICE	((short)	1504	),
  /** Extended route type: licensed taxi service (1505) */
  LICENSED_TAXI_SERVICE	((short)	1505	),
  /** Extended route type: private hire service vehicle (1506) */
  PRIVATE_HIRE_SERVICE_VEHICLE	((short)	1506	),
  /** Extended route type: all taxi services (1507) */
  ALL_TAXI_SERVICES	((short)	1507	),
    /* various continued */
  /** Extended route type: miscellaneous service (1700) */
  MISCELLANEOUS_SERVICE	((short)	1700	),
  /** Extended route type: horse-drawn carriage (1702) */
  HORSE_DRAWN_CARRIAGE	((short)	1702	);


  private final short value;

  /**
   * Bootstrap to have access to default interface methods
   * @return instance of enum
   */
  private static RouteType dummyInstance(){
    return RouteType.values()[0];
  }

  /**
   * Constructor
   * @param value numeric value of the type
   */
  RouteType(short value){
    this.value = value;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public Short getValue(){
    return value;
  }

  /**
   * Create from internal value
   *
   * @param value to base on
   * @return created enum
   */
  public static RouteType of(short value){
    return dummyInstance().createFromValues(RouteType::values,value);
  }

  /**
   * Collect the route type belonging to the given value. It is assumed any non-null, non-empty value can be parsed as a short. If not this is logged
   * and null is returned.
   *
   * @param value to extract enum for
   * @return the route type found, null when not present
   */
  public static RouteType parseFrom(String value){
    try{
      return of(Short.valueOf(value));
    }catch (Exception e){
      /* a value that is no route type is reported against the route it was read for, where it can be counted and
       * held against the feed, rather than here where it is read afresh each time it is asked for */
      return null;
    }
  }

  /**
   * Collect all route types in the given value range
   *
   * @param minValue to consider (inclusive)
   * @param maxValue to consider (inclusive)
   * @return found entries, empty set if none found
   */
  public static Set<RouteType> getInValueRange(short minValue, short maxValue){
    Set<RouteType> found = new HashSet<>();
    for (short i = minValue; i <= maxValue; i++) {
      RouteType currValue = of(i);
      if(currValue == null){
        continue;
      }
      found.add(currValue);
    }
    return found;
  }

}
