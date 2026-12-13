package org.goplanit.gtfs.enums;

import java.io.UnsupportedEncodingException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;

/**
 * List of all available GTFS keys used in GTFS files
 * 
 * @author markr
 *
 */
public enum GtfsKeyType {

  /** agency_id: identifies a transit agency */
  AGENCY_ID("agency_id"),
  /** agency_email: email address of the agency's customer service */
  AGENCY_EMAIL("agency_email"),
  /** agency_fare_url: URL of a web page where riders can buy tickets or other fare instruments */
  AGENCY_FARE_URL("agency_fare_url"),
  /** agency_lang: primary language used by the agency */
  AGENCY_LANG("agency_lang"), 
  /** agency_name: full name of the transit agency */
  AGENCY_NAME("agency_name"),
  /** agency_phone: voice telephone number of the agency */
  AGENCY_PHONE("agency_phone"), 
  /** agency_timezone: timezone where the agency is located */
  AGENCY_TIMEZONE("agency_timezone"),
  /** agency_url: URL of the transit agency */
  AGENCY_URL("agency_url"),
  /** arrival_time: arrival time at the stop for a trip */
  ARRIVAL_TIME("arrival_time"),
  /** attribution_email: email address of the organization in an attribution */
  ATTRIBTUION_EMAIL("attribution_email"),  
  /** attribution_id: identifies an attribution for the dataset */
  ATTRIBUTION_ID("attribution_id"), 
  /** attribution_phone: phone number of the organization in an attribution */
  ATTRIBUTION_PHONE("attribution_phone"),
  /** attribution_url: URL of the organization in an attribution */
  ATTRIBUTION_URL("attribution_url"),  
  /** bikes_allowed: whether bikes are allowed on a trip */
  BIKES_ALLOWED("bikes_allowed"),
  /** block_id: identifies the block to which a trip belongs */
  BLOCK_ID("block_id"),
  /** contains_id: identifies a fare zone a rider passes through, used in fare rules */
  CONTAINS_ID("contains_id"),
  /** continuous_drop_off: whether a rider can alight anywhere along the vehicle's travel path */
  CONTINUOUS_DROP_OFF("continuous_drop_off"), 
  /** continuous_pickup: whether a rider can board anywhere along the vehicle's travel path */
  CONTINUOUS_PICKUP("continuous_pickup"),
  /** currency_type: currency used to pay a fare */
  CURRENCY_TYPE("currency_type"),
  /** date: date of a service exception in calendar_dates */
  DATE("date"),
  /** default_lang: default language of the feed text */
  DEFAULT_LANG("default_lang"),  
  /** departure_time: departure time from the stop for a trip */
  DEPARTURE_TIME("departure_time"),
  /** destination_id: identifies the destination fare zone in fare rules */
  DESTINATION_ID("destination_id"),
  /** direction_id: direction of travel of a trip */
  DIRECTION_ID("direction_id"),
  /** drop_off_type: drop off method at a stop */
  DROP_OFF_TYPE("drop_off_type"),
  /** end_date: end service day of a service interval in calendar */
  END_DATE("end_date"),
  /** end_time: time at which service changes or ends in frequencies */
  END_TIME("end_time"),
  /** exact_times: whether frequency based trips are exactly scheduled */
  EXACT_TIMES("exact_times"), 
  /** exception_type: whether service is added or removed on a date in calendar_dates */
  EXCEPTION_TYPE("exception_type"),
  /** fare_id: identifies a fare class */
  FARE_ID("fare_id"),
  /** field_name: name of the field to translate */
  FIELD_NAME("field_name"),
  /** feed_contact_email: email address for communication about the feed */
  FEED_CONTACT_EMAIL("feed_contact_email"), 
  /** feed_contact_url: URL for contact information about the feed */
  FEED_CONTACT_URL("feed_contact_url"),
  /** feed_end_date: last day of service the feed provides information for */
  FEED_END_DATE("feed_end_date"),   
  /** feed_lang: default language of the text in the feed */
  FEED_LANG("feed_lang"),
  /** feed_publisher_name: full name of the organization that publishes the feed */
  FEED_PUBLISHER_NAME("feed_publisher_name"), 
  /** feed_publisher_url: URL of the organization that publishes the feed */
  FEED_PUBLISHER_URL("feed_publisher_url"),
  /** feed_start_date: first day of service the feed provides information for */
  FEED_START_DATE("feed_start_date"),  
  /** feed_version: version of the feed */
  FEED_VERSION("feed_version"),  
  /** field_value: value to translate, instead of a record id */
  FIELD_VALUE("field_value"),  
  /** friday: whether service is available on Fridays */
  FRIDAY("friday"),
  /** from_stop_id: identifies the stop or station where a connection begins */
  FROM_STOP_ID("from_stop_id"), 
  /** headway_secs: time in seconds between departures from the same stop for frequency based trips */
  HEADWAY_SECS("headway_secs"),
  /** is_authority: whether the organization in an attribution is an authority */
  IS_AUTHORITY("is_authority"),
  /** is_bidirectional: direction in which a pathway can be used */
  IS_BIDIRECTIONAL("is_bidirectional"),
  /** is_producer: whether the organization in an attribution is a producer */
  IS_PRODUCER("is_producer"), 
  /** is_operator: whether the organization in an attribution is an operator */
  IS_OPERATOR("is_operator"),   
  /** language: language of a translation */
  LANGUAGE("language"),
  /** length: horizontal length in meters of a pathway */
  LENGTH("length"),
  /** level_id: identifies a level in a station */
  LEVEL_ID("level_id"),
  /** level_index: numeric index of a level, indicating its position relative to other levels */
  LEVEL_INDEX("level_index"), 
  /** level_name: name of a level as seen by the rider */
  LEVEL_NAME("level_name"),  
  /** location_type: type of location of a stop */
  LOCATION_TYPE("location_type"),
  /** max_slope: maximum slope ratio of a pathway */
  MAX_SLOPE("max_slope"),
  /** min_transfer_time: amount of time in seconds needed to transfer between the given stops */
  MIN_TRANSFER_TIME("min_transfer_time"),
  /** min_width: minimum width of a pathway in meters */
  MIN_WIDTH("min_width"),
  /** monday: whether service is available on Mondays */
  MONDAY("monday"),
  /** origin_id: identifies the origin fare zone in fare rules */
  ORIGIN_ID("origin_id"),
  /** organization_name: name of the organization the dataset is attributed to */
  ORGANIZATION_NAME("organization_name"),
  /** parent_station: identifies the parent location of a stop */
  PARENT_STATION("parent_station"),  
  /** pathway_id: identifies a pathway */
  PATHWAY_ID("pathway_id"),  
  /** pathway_mode: type of pathway between the given from and to stops */
  PATHWAY_MODE("pathway_mode"),
  /** payment_method: when the fare must be paid */
  PAYMENT_METHOD("payment_method"), 
  /** pickup_type: pickup method at a stop */
  PICKUP_TYPE("pickup_type"),  
  /** platform_code: platform identifier of a platform stop */
  PLATFORM_CODE("platform_code"),
  /** price: fare price in the unit given by currency_type */
  PRICE("price"),
  /** record_id: identifies the record of the field to translate */
  RECORD_ID("record_id"),
  /** record_sub_id: helps identify the record to translate when the table has no unique id */
  RECORD_SUB_ID("record_sub_id"),
  /** reversed_signposted_as: public facing text on signage when a pathway is used in reverse */
  REVERSE_SIGNPOSTED_AS("reversed_signposted_as"),
  /** route_color: route color designation that matches public facing material */
  ROUTE_COLOR("route_color"), 
  /** route_desc: description of a route */
  ROUTE_DESC("route_desc"),
  /** route_id: identifies a route */
  ROUTE_ID("route_id"),
  /** route_long_name: full name of a route */
  ROUTE_LONG_NAME("route_long_name"),   
  /** route_short_name: short name of a route */
  ROUTE_SHORT_NAME("route_short_name"),
  /** route_sort_order: orders the routes for presentation to customers */
  ROUTE_SORT_ORDER("route_sort_order"),
  /** route_text_color: legible color to use for text drawn against route_color */
  ROUTE_TEXT_COLOR("route_text_color"),
  /** route_type: type of transportation used on a route */
  ROUTE_TYPE("route_type"), 
  /** route_url: URL of a web page about a route */
  ROUTE_URL("route_url"),
  /** saturday: whether service is available on Saturdays */
  SATURDAY("saturday"), 
  /** service_id: identifies a set of dates when service is available */
  SERVICE_ID("service_id"),
  /** shape_dist_traveled: actual distance traveled along the shape from the first shape point */
  SHAPE_DIST_TRAVELED("shape_dist_traveled"),  
  /** shape_id: identifies a shape */
  SHAPE_ID("shape_id"),
  /** shape_pt_lat: latitude of a shape point */
  SHAPE_PT_LAT("shape_pt_lat"), 
  /** shape_pt_lon: longitude of a shape point */
  SHAPE_PT_LON("shape_pt_lon"), 
  /** shape_pt_sequence: order in which shape points connect to form the shape */
  SHAPE_PT_SEQUENCE("shape_pt_sequence"),
  /** signposted_as: public facing text on signage to help riders navigate a pathway */
  SIGNPOSTED_AS("signposted_as"),
  /** start_date: start service day of a service interval in calendar */
  START_DATE("start_date"),
  /** start_time: time at which the first vehicle departs from the first stop with the given headway */
  START_TIME("start_time"), 
  /** stop_code: short text or number that identifies a stop for riders */
  STOP_CODE("stop_code"),
  /** stop_desc: description of a stop */
  STOP_DESC("stop_desc"),
  /** stop_headsign: text that appears on signage identifying the trip's destination to riders at a stop */
  STOP_HEADSIGN("stop_headsign"),   
  /** stop_id: identifies a stop or other location */
  STOP_ID("stop_id"),  
  /** stop_lat: latitude of a stop */
  STOP_LAT("stop_lat"), 
  /** stop_lon: longitude of a stop */
  STOP_LON("stop_lon"), 
  /** stop_name: name of a stop */
  STOP_NAME("stop_name"),
  /** stop_sequence: order of stops for a particular trip */
  STOP_SEQUENCE("stop_sequence"),  
  /** stop_timezone: timezone of a stop */
  STOP_TIMEZONE("stop_timezone"), 
  /** stop_url: URL of a web page about a stop */
  STOP_URL("stop_url"),  
  /** sunday: whether service is available on Sundays */
  SUNDAY("sunday"),  
  /** stair_count: number of stairs of a pathway */
  STAIR_COUNT("stair_count"),
  /** table_name: table containing the field to translate */
  TABLE_NAME("table_name"),
  /** thursday: whether service is available on Thursdays */
  THURSDAY("thursday"), 
  /** timepoint: whether arrival and departure times for a stop are exact or approximate */
  TIMEPOINT("timepoint"),
  /** to_stop_id: identifies the stop or station where a connection ends */
  TO_STOP_ID("to_stop_id"),
  /** transfers: number of transfers permitted on a fare */
  TRANSFERS("transfers"),
  /** transfer_duration: length of time in seconds before a transfer expires */
  TRANSFER_DURATION("transfer_duration"),
  /** transfer_type: type of connection between the given from and to stops */
  TRANSFER_TYPE("transfer_type"),
  /** translation: translated value */
  TRANSLATION("translation"),  
  /** traversal_time: average time in seconds needed to walk through a pathway */
  TRAVERSAL_TIME("traversal_time"),
  /** tuesday: whether service is available on Tuesdays */
  TUESDAY("tuesday"),  
  /** trip_id: identifies a trip */
  TRIP_ID("trip_id"),
  /** trip_headsign: text that appears on signage identifying the trip's destination to riders */
  TRIP_HEADSIGN("trip_headsign"),
  /** trip_short_name: public facing text used to identify a trip to riders */
  TRIP_SHORT_NAME("trip_short_name"),
  /** wednesday: whether service is available on Wednesdays */
  WEDNESDAY("wednesday"),
  /** wheelchair_accessible: whether a trip is wheelchair accessible */
  WHEELCHAIR_ACCESSIBLE("wheelchair_accessible"),
  /** wheelchair_boarding: whether wheelchair boardings are possible from a stop */
  WHEELCHAIR_BOARDING("wheelchair_boarding"),  
  /** zone_id: identifies the fare zone of a stop */
  ZONE_ID("zone_id");    
    
  /** literal column name in GTFS file */
  private final String value;
  
  /** Create a GTFS key type
   * 
   * @param value to use
   */
  private GtfsKeyType(String value){
    this.value = value;
  }
  
  /** Get the value of the enum
   * 
   * @return value of the enum
   */
  public String value() {
    return value;
  }

  /** Verify if value is present in provided enumset's values (ignoring case)
   * 
   * @param supportedKeys to check
   * @param value to check
   * @return true when present, false otherwise
   */
  public static boolean valueIn(EnumSet<GtfsKeyType> supportedKeys, String value) {
    return supportedKeys.stream().anyMatch( entry -> entry.value.equalsIgnoreCase(value));
  }

  /** Construct enum from given value (ignoring case)
   * 
   * @param value to construct enum from
   * @return GtfsKeyType produced
   */
  public static Optional<GtfsKeyType> fromValue(String value) {
    return Arrays.stream(values()).filter( key -> key.value.equalsIgnoreCase(value)).findFirst();
  }
  
}
