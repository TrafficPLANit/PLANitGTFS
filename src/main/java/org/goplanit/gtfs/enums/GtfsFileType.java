package org.goplanit.gtfs.enums;

/**
 * Supported GTFS file types and their corresponding (default) file name in which entries are expected to be found
 * 
 * @author markr
 *
 */
public enum GtfsFileType {
    
  /** agency.txt: transit agencies with service represented in the dataset */
  AGENCIES("agency.txt"),
  /** attributions.txt: organizations the dataset is attributed to */
  ATTRIBUTIONS("attributions.txt"),
  /** calendar.txt: service dates on a weekly schedule with start and end dates */
  CALENDARS("calendar.txt"),
  /** calendar_dates.txt: exceptions to the service dates in calendar.txt */
  CALENDAR_DATES("calendar_dates.txt"),
  /** fare_attributes.txt: fare information for an agency's routes */
  FARE_ATTRIBUTES("fare_attributes.txt"),
  /** fare_rules.txt: rules to apply fares for itineraries */
  FARE_RULES("fare_rules.txt"),
  /** feed_info.txt: information about the dataset itself */
  FEED_INFO("feed_info.txt"),
  /** frequencies.txt: headways for trips with no fixed schedule */
  FREQUENCIES("frequencies.txt"),
  /** levels.txt: levels within stations */
  LEVELS("levels.txt"),
  /** pathways.txt: pathways linking together locations within stations */
  PATHWAYS("pathways.txt"),
  /** routes.txt: transit routes */
  ROUTES("routes.txt"),
  /** stop_times.txt: times a vehicle arrives at and departs from stops for each trip */
  STOP_TIMES("stop_times.txt"),  
  /** stops.txt: stops where vehicles pick up or drop off riders, and stations and station entrances */
  STOPS("stops.txt"), 
  /** transfers.txt: rules for making connections at transfer points between routes */
  TRANSFERS("transfers.txt"),
  /** translations.txt: translations of public facing values */
  TRANSLATIONS("translations.txt"),
  /** trips.txt: trips for each route */
  TRIPS("trips.txt"), 
  /** shapes.txt: rules for mapping vehicle travel paths */
  SHAPES("shapes.txt");       

  private final String value;
  
  /** Create a GTFS file type
   * 
   * @param value to use
   */
  private GtfsFileType(String value){
    this.value = value;
  }
  
  /** Get the value of the enum
   * 
   * @return value of the enum
   */
  public String value() {
    return value;
  }
  
}
