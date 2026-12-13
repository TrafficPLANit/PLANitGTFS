package org.goplanit.gtfs.entity;

import java.util.EnumSet;

import org.goplanit.gtfs.enums.GtfsKeyType;

/**
 * In memory representation of a GTFS entry in stop_times.txt
 * 
 * @author markr
 *
 */
public class GtfsStopTime extends GtfsObject {
  
  /** Supported keys for a GTFS stop time instance */
  public static final EnumSet<GtfsKeyType> SUPPORTED_KEYS =
      EnumSet.of(
          GtfsKeyType.TRIP_ID,
          GtfsKeyType.ARRIVAL_TIME,
          GtfsKeyType.DEPARTURE_TIME,
          GtfsKeyType.STOP_ID,
          GtfsKeyType.STOP_SEQUENCE,
          GtfsKeyType.STOP_HEADSIGN,
          GtfsKeyType.PICKUP_TYPE,
          GtfsKeyType.DROP_OFF_TYPE,
          GtfsKeyType.CONTINUOUS_PICKUP,
          GtfsKeyType.CONTINUOUS_DROP_OFF,
          GtfsKeyType.SHAPE_DIST_TRAVELED,
          GtfsKeyType.TIMEPOINT);

  /** Create a GTFS stop time without any values set */
  public GtfsStopTime(){
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public EnumSet<GtfsKeyType> getSupportedKeys() {
    return SUPPORTED_KEYS;
  }

  /**
   * String of all key value pairs of this GTFS entity
   * @return created string
   */
  @Override
  public String toString(){
    var sb = new StringBuilder("STOP_TIME: ");
    super.appendKeyValues(sb);
    return sb.toString();
  }

  /**
   * Collect the id of the trip the stop time belongs to
   *
   * @return trip id
   */
  public String getTripId() {
    return get( GtfsKeyType.TRIP_ID);
  }

  /**
   * Collect the id of the stop the trip visits
   *
   * @return stop id
   */
  public String getStopId() {
    return get( GtfsKeyType.STOP_ID);
  }

  /**
   * Collect the arrival time as given in the feed, e.g. 08:15:00
   *
   * @return arrival time, null when absent
   */
  public String getArrivalTime() { return get(GtfsKeyType.ARRIVAL_TIME); }

  /**
   * Collect the departure time as given in the feed, e.g. 08:16:00
   *
   * @return departure time, null when absent
   */
  public String getDepartureTime() { return get(GtfsKeyType.DEPARTURE_TIME); }

  /**
   * Collect the position of this stop along its trip, i.e. GTFS field stop_sequence. Values increase along the trip
   * but need not be consecutive, and together with the trip id they identify a stop time uniquely, which a stop id
   * does not since a trip may call at the same stop more than once
   *
   * @return stop sequence
   */
  public String getStopSequence() { return get(GtfsKeyType.STOP_SEQUENCE); }

  /**
   * Distance travelled along the trip's shape from its first stop to this one, in the unit the feed uses. GTFS states
   * no unit for it: each feed picks its own without saying which, so where the unit matters it is inferred from where
   * the stops are, see
   * {@link org.goplanit.gtfs.util.GtfsShapeDistTraveledUtils#findShapeDistTraveledUnit(java.util.Collection)}
   *
   * @return shape distance traveled, null or blank when the feed does not give it
   */
  public String getShapeDistTraveled() { return get(GtfsKeyType.SHAPE_DIST_TRAVELED); }

}
