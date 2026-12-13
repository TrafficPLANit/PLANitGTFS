package org.goplanit.gtfs.enums;

import org.goplanit.gtfs.entity.*;

/**
 * The available supported object types and their corresponding class. the value represents the in memory class that is used to 
 * represent this GTFS entity.
 * 
 * @author markr
 *
 */
public enum GtfsObjectType {

  /** Transit agency, from agency.txt */
  AGENCY(GtfsAgency.class),
  /** Attribution of the dataset to an organization, from attributions.txt */
  ATTRIBUTION(GtfsAttribution.class),
  /** Service dates on a weekly schedule, from calendar.txt */
  CALENDAR(GtfsCalendar.class),
  /** Exception to the service dates, from calendar_dates.txt */
  CALENDAR_DATE(GtfsCalendarDate.class),
  /** Fare information, from fare_attributes.txt */
  FARE_ATTRIBUTE(GtfsFareAttribute.class),
  /** Rule for applying a fare to an itinerary, from fare_rules.txt */
  FARE_RULE(GtfsFareRule.class),
  /** Information about the dataset, from feed_info.txt */
  FEED_INFO(GtfsFeedInfo.class),
  /** Headway for a trip with no fixed schedule, from frequencies.txt */
  FREQUENCY(GtfsFrequency.class),
  /** Level in a station, from levels.txt */
  LEVEL(GtfsLevel.class),
  /** Pathway linking locations within a station, from pathways.txt */
  PATHWAY(GtfsPathway.class),
  /** Transit route, from routes.txt */
  ROUTE(GtfsRoute.class),
  /** Shape point of the path a vehicle travels, from shapes.txt */
  SHAPE(GtfsShape.class),
  /** Stop or other location, from stops.txt */
  STOP(GtfsStop.class),
  /** Time a vehicle arrives at and departs from a stop for a trip, from stop_times.txt */
  STOP_TIME(GtfsStopTime.class),
  /** Rule for making a connection between routes, from transfers.txt */
  TRANSFER(GtfsTransfer.class),
  /** Translation of a public facing value, from translations.txt */
  TRANSLATION(GtfsTranslation.class),
  /** Trip of a route, from trips.txt */
  TRIP(GtfsTrip.class); 

  /** value representing the class that goes with the object type enum */
  private final Class<? extends GtfsObject> value;
  
  /** Create a GTFS file type
   * 
   * @param value to use
   */
  private GtfsObjectType(Class<? extends GtfsObject> value){
    this.value = value;
  }
  
  /** Get the value of the enum
   * 
   * @return value of the enum
   */
  public Class<? extends GtfsObject> value() {
    return value;
  }
}

