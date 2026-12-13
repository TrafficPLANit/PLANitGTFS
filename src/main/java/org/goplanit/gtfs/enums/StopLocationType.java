package org.goplanit.gtfs.enums;

import org.goplanit.utils.enums.EnumOf;
import org.goplanit.utils.enums.EnumValue;
import org.goplanit.utils.misc.StringUtils;


/**
 * Defines the different stop location types:
 * <ul>
 *   <li>STOP_PLATFORM (0 or null or ""): A location where passengers board or disembark from a transit vehicle. Is
 *   called a platform when defined within a parent_station.</li>
 *   <li>STATION (1): A physical structure or area that contains one or more platform</li>
 *   <li>ENTRANCE_EXIT (2): A location where passengers can enter or exit a station from the street. If an
 *   entrance/exit belongs to multiple stations, it can be linked by pathways to both, but the data provider must pick
 *   one of them as parent.</li>
 *   <li>GENERIC_NODE (3): A location within a station, not matching any other location_type, which can be used to
 *   link together pathways defined in pathways.txt.</li>
 *   <li>BOARDING_AREA (4):  A specific location on a platform, where passengers can board and/or alight vehicles </li>
 * </ul>
 *
 * @author markr
 */
public enum StopLocationType implements EnumOf<StopLocationType, Short>, EnumValue<Short> {
  /** Stop or platform (0 or blank): location where passengers board or disembark from a transit vehicle */
  STOP_PLATFORM ((short) 0),
  /** Station (1): physical structure or area that contains one or more platforms */
  STATION ((short)1),
  /** Entrance or exit (2): location where passengers can enter or exit a station from the street */
  ENTRANCE_EXIT ((short)2),
  /** Generic node (3): location within a station used to link together pathways */
  GENERIC_NODE ((short)3),
  /** Boarding area (4): specific location on a platform where passengers can board and/or alight vehicles */
  BOARDING_AREA ((short)4);


  private final short value;

  /**
   * Bootstrap to have access to default interface methods
   * @return instance of enum
   */
  private static StopLocationType dummyInstance(){
    return StopLocationType.values()[0];
  }

  /**
   * Constructor
   * @param value numeric value of the type
   */
  StopLocationType(short value){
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
   * Extract the enum based on its internal value (if matched)
   *
   * @param value to base enum on
   * @return found match
   */
  public static StopLocationType of(Short value){
    return dummyInstance().createFromValues(StopLocationType::values,value);
  }

  /**
   * Collect the stop location type belonging to the given value. It is assumed any non-null, non-empty value can be parsed as a short. If not this is logged
   * and null is returned. In case of a blank or null input the location type defaults to STOP_PLATFORM
   *
   * @param value to extract enum for
   * @return the stop location type found, null when not present
   */
  public static StopLocationType parseFrom(String value){
    try{

      if(StringUtils.isNullOrBlank(value)){
        return STOP_PLATFORM;
      }

      return of(Short.valueOf(value));
    }catch (Exception e){
      /* a value that is no location type is reported against the stop it was read for, where it can be counted and
       * held against the feed, rather than here where it is read afresh each time it is asked for */
      return null;
    }
  }
}
