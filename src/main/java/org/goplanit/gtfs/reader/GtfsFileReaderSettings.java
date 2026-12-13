package org.goplanit.gtfs.reader;

import java.nio.charset.Charset;
import java.util.*;

import org.goplanit.gtfs.enums.GtfsColumnType;
import org.goplanit.gtfs.enums.GtfsKeyType;

/**
 * General settings applicable to all GTFS file readers
 * 
 * @author markr
 *
 */
public class GtfsFileReaderSettings {

  /** track explicitly excluded columns from parsing */
  private final Set<GtfsKeyType> excludedColumns = new HashSet<>();

  /** log information regarding creating file input streams for individual GTFS files while parsing (useful for debugging) */
  private boolean logFileInputStreamInformation = false;

  
  /** Default constructor */
  public GtfsFileReaderSettings(){
  }

  /** Exclude one or more columns from in memory object to for example reduce the memory footprint
   * 
   * @param columnsToExclude the columns to actively exclude
   */
  public void excludeColumns(GtfsKeyType... columnsToExclude) {
    Arrays.stream(columnsToExclude).forEach( key -> excludedColumns.add(key));
  }

  /** Exclude one or more columns from in memory object to for example reduce the memory footprint
   *
   * @param columnsToExcludeIter the columns to actively exclude
   */
  public void excludeColumns(Iterator<GtfsKeyType> columnsToExcludeIter) {
    columnsToExcludeIter.forEachRemaining( key -> excludedColumns.add(key));
  }
  
  /** the excluded columns (unmodifiable)
   * 
   * @return excluded columns
   */
  public Set<GtfsKeyType> getExcludedColumns() {
    return Collections.unmodifiableSet(excludedColumns);
  }

  /** Verify if a column is excluded
   * 
   * @param column to check based on the GTFS key type it corresponds to
   * @return true when excluded, false otherwise
   */
  public boolean isExcludedColumn(GtfsKeyType column) {
    return excludedColumns.contains(column);
  }

  /**
   * Set the flag for logging input stream creation logging during execution
   *
   * @param flag to set
   */
  public void setLogGtfsFileInputStreamInfo(boolean flag){
    logFileInputStreamInformation = flag;
  }

  /**
   * Collect the flag for logging input stream creation logging during execution
   *
   * @return flag as it is set
   */
  public boolean isLogGtfsFileInputStreamInfo(){
    return logFileInputStreamInformation;
  }

}
