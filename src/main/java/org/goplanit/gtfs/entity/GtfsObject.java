package org.goplanit.gtfs.entity;

import java.util.EnumMap;
import java.util.EnumSet;

import org.goplanit.gtfs.enums.GtfsKeyType;

/**
 * Base class for any GTFS memory model object with key value pairs for the data
 * 
 * @author markr
 *
 */
public abstract class GtfsObject {

  /** track key value pairs */
  EnumMap<GtfsKeyType, String> keyValueMap = new EnumMap<>(GtfsKeyType.class);

  /** Create a GTFS object without any key value pairs */
  public GtfsObject(){
  }

  /**
   * Append values to provided string builder
   * @param sb to append to
   */
  protected void appendKeyValues(StringBuilder sb) {
    keyValueMap.forEach( (k,v) -> {
      sb.append(k.value());
      sb.append(" ");
      sb.append(v==null ? "n/a" : v);
      sb.append(", ");
    });
    sb.deleteCharAt(sb.length()-1);
  }
  
  /**
   * Collect the value of a key
   *
   * @param key to collect the value of
   * @return value, null when absent
   */
  public String get(GtfsKeyType key) {
    return keyValueMap.get(key);
  }
  
  /**
   * Set the value of a key
   *
   * @param key to set the value of
   * @param value to set
   * @return value it replaced, null when there was none
   */
  public String put(GtfsKeyType key, String value) {
    return keyValueMap.put(key, value);
  }  
  
  /**
   * Verify if a value is present for a key
   *
   * @param key to verify
   * @return true when present, false otherwise
   */
  public boolean containsKey(GtfsKeyType key) {
    return keyValueMap.containsKey(key);
  }  
  
  /** All supported keys for this GTFS object
   * 
   * @return supported keys
   */
  public abstract EnumSet<GtfsKeyType> getSupportedKeys();


}
