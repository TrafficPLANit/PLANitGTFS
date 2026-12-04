package org.goplanit.gtfs.converter;

import org.goplanit.gtfs.converter.intermodal.GtfsIntermodalReaderSettings;
import org.goplanit.gtfs.converter.service.GtfsRouteNamesSettingsConverter;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.utils.settings.CoordinateSettingsConverter;
import org.goplanit.utils.settings.PolygonSettingsConverter;
import org.goplanit.utils.settings.SettingsSchema;

import java.util.List;

/**
 * The layout of the GTFS reader settings sources: the keys the services and the stops settings share at the top level,
 * then the section of the services settings or of the stops settings, or the section {@code intermodal} giving the
 * settings of both
 * <p>
 * For example, a services reader's source, and an intermodal reader's source naming it, the stops keys
 * inline:
 * </p>
 * <pre>
 * planitGtfsReaderSettings: 1
 * inputSource: sydney_gtfs.zip
 * country: Australia
 * services:
 *   dayOfWeek: THURSDAY
 *
 * planitGtfsReaderSettings: 1
 * routeTypeChoice: EXTENDED
 * intermodal:
 *   services: services.yaml
 *   zoning:
 *     removeUnusedTransferZones: false
 * </pre>
 * <p>
 * The header and the keys at the top level are on {@link GtfsReaderYamlKeyedSettings}, the sections on
 * {@link GtfsServicesReaderSettings}, {@link GtfsZoningReaderSettings} and {@link GtfsIntermodalReaderSettings}, and
 * the route type choice on the constructors that take it ({@link GtfsReaderYamlKeyedSettings#ROUTE_TYPE_CHOICE_KEY}).
 * The bounding area is made by {@link PolygonSettingsConverter}, the location of a stop by
 * {@link CoordinateSettingsConverter} and the names of the routes of the route lists by
 * {@link GtfsRouteNamesSettingsConverter}. One schema serves every GTFS reader; the services reader settings take the
 * services section only, and the intermodal settings their own section, the route type choice given beside it.
 * </p>
 *
 * @author markr
 */
public final class GtfsReaderSettingsSchema {

  /** Not instantiable, everything is static */
  private GtfsReaderSettingsSchema() {
  }

  /** the schema of every GTFS reader settings source */
  public static final SettingsSchema SCHEMA = new SettingsSchema(
      List.of(new PolygonSettingsConverter(), new CoordinateSettingsConverter(), new GtfsRouteNamesSettingsConverter()),
      GtfsServicesReaderSettings.class, GtfsZoningReaderSettings.class, GtfsIntermodalReaderSettings.class);
}
