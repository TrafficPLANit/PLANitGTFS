package org.goplanit.gtfs.enums;

/**
 * Options regarding the presence of a GTFS file type
 * 
 * @author markr
 *
 */
public enum GtfsFileTypePresence {
    
  /** File must be included in the feed */
  REQUIRED,
  /** File may be omitted from the feed */
  OPTIONAL,
  /** File is required under certain conditions only */
  CONDITIONALLY_REQUIRED;
}
