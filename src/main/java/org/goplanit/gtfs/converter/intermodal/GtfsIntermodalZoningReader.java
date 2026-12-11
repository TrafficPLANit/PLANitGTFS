package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.gtfs.converter.zoning.GtfsZoningReader;
import org.goplanit.gtfs.converter.zoning.GtfsZoningReaderSettings;
import org.goplanit.gtfs.converter.zoning.handler.GtfsZoningHandlerData;
import org.goplanit.gtfs.util.GtfsTransferZoneHelper;
import org.goplanit.network.ServiceNetwork;
import org.goplanit.service.routed.RoutedServices;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.zoning.Zoning;
import org.locationtech.jts.geom.Point;

import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Used only by {@link GtfsIntermodalReader}: the GTFS zoning reader as the second stage of the intermodal parse. It
 * leaves its coverage report to the intermodal reader, and keeps what the intermodal reader passes on to the
 * integrator.
 * <p>
 * Why: the intermodal reader links the zoning reader to the integrator, by the transfer zone and location of each GTFS
 * stop, which zones the reader created, and attaching a stop to another zone. Only that link needs them, so they are
 * kept here, made from the handler data once the main processing is done, rather than on the zoning reader. How the
 * zoning is read does not change.
 * </p>
 */
final class GtfsIntermodalZoningReader extends GtfsZoningReader {

  /** the logger */
  private static final Logger LOGGER = Logger.getLogger(GtfsIntermodalZoningReader.class.getCanonicalName());

  /**
   * Give what was asked for, logging a warning when it is not there because {@link #read()} has yet to run
   *
   * @param madeByRead what {@link #read()} made, null before it ran
   * @param description of what was asked for, for the warning
   * @return madeByRead
   * @param <T> type of what was asked for
   */
  private static <T> T warnIfNotYetRead(T madeByRead, String description) {
    if(madeByRead == null){
      LOGGER.warning(String.format(
          "Unable to provide %s before read() has been invoked on reader, ignored", description));
    }
    return madeByRead;
  }

  /** function that allows user to map a GTFS stop id to the underlying transfer zone
   * (after {@link #read()} has been invoked) */
  private Function<String, TransferZone> gtfsStopIdToTransferZoneMapping;

  /** function that gives the location of a GTFS stop mapped to a transfer zone, in WGS84 (after {@link #read()}) */
  private Function<String, Point> gtfsStopIdToLocationMapping;

  /** test of whether this reader created a transfer zone, for a GTFS stop no existing zone matched (after
   * {@link #read()}) */
  private Predicate<TransferZone> isCreatedTransferZone;

  /** attaches a mapped GTFS stop, by its id, to another transfer zone, as this reader attaches a stop to a zone it
   * matches, the mapping following (after {@link #read()}) */
  private BiConsumer<String, TransferZone> attachGtfsStopToTransferZone;

  /**
   * Constructor, the reader leaving its coverage report to the intermodal reader, which reports on every stage once
   * they have run
   *
   * @param settings to use
   * @param zoningToPopulate the zoning to populate further beyond its existing transfer zones
   * @param serviceNetwork read by the services reader from the same GTFS source
   * @param routedServices read by the services reader from the same GTFS source
   */
  protected GtfsIntermodalZoningReader(
      GtfsZoningReaderSettings settings,
      Zoning zoningToPopulate,
      ServiceNetwork serviceNetwork,
      RoutedServices routedServices) {
    super(settings, zoningToPopulate, serviceNetwork, routedServices);
    suppressCoverageReport();
  }

  /**
   * Conduct main processing step of zoning reader, then make what the intermodal reader passes on to the integrator
   * from the stops mapped to transfer zones
   *
   * @param zoningHandlerData to use
   */
  @Override
  protected void doMainProcessing(GtfsZoningHandlerData zoningHandlerData) {
    super.doMainProcessing(zoningHandlerData);
    gtfsStopIdToTransferZoneMapping = zoningHandlerData.createGtfsStopToTransferZoneMappingFunction();
    gtfsStopIdToLocationMapping = gtfsStopId -> {
      var gtfsStop = zoningHandlerData.getMappedGtfsStop(gtfsStopId);
      return gtfsStop != null ? gtfsStop.getLocationAsPoint() : null;
    };
    isCreatedTransferZone = zoningHandlerData::isCreatedTransferZone;
    attachGtfsStopToTransferZone = (gtfsStopId, transferZone) -> {
      var gtfsStop = zoningHandlerData.getMappedGtfsStop(gtfsStopId);
      GtfsTransferZoneHelper.attachGtfsStopToTransferZone(gtfsStop, transferZone);
      zoningHandlerData.registerMappedGtfsStop(gtfsStop, transferZone);
    };
  }

  /**
   * Provide mapping between GTFS Stop id and its found/created PLANit transfer zone (if any)
   *
   * @return function that takes a GTFS stop id (String) and produces the PLANit transfer zone that goes with it if any)
   */
  protected Function<String, TransferZone> getGtfsStopIdToTransferZoneMapping() {
    return warnIfNotYetRead(gtfsStopIdToTransferZoneMapping, "GTFS Stop id to transfer zone mapping");
  }

  /**
   * Provide the location of each GTFS stop mapped to a transfer zone, in the GTFS CRS (WGS84)
   *
   * @return function that takes a GTFS stop id and gives its location, null for a stop not mapped
   */
  protected Function<String, Point> getGtfsStopIdToLocationMapping() {
    return warnIfNotYetRead(gtfsStopIdToLocationMapping, "GTFS Stop id to location mapping");
  }

  /**
   * Provide the test of whether this reader created a transfer zone, for a GTFS stop no existing zone matched
   *
   * @return the test, true for a zone this reader created
   */
  protected Predicate<TransferZone> getCreatedTransferZonePredicate() {
    return warnIfNotYetRead(isCreatedTransferZone, "the created transfer zone test");
  }

  /**
   * Provide the function attaching a mapped GTFS stop, by its id, to another transfer zone, as this reader attaches a
   * stop to a zone it matches: the stop's id, name and platform code on the zone, and the mapping from the stop to the
   * zone, which {@link #getGtfsStopIdToTransferZoneMapping()} then gives
   *
   * @return the function, taking a GTFS stop id and the transfer zone to attach it to
   */
  protected BiConsumer<String, TransferZone> getAttachGtfsStopToTransferZoneFunction() {
    return warnIfNotYetRead(attachGtfsStopToTransferZone, "the GTFS stop attaching function");
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void reset() {
    super.reset();
    gtfsStopIdToTransferZoneMapping = null;
    gtfsStopIdToLocationMapping = null;
    isCreatedTransferZone = null;
    attachGtfsStopToTransferZone = null;
  }
}
