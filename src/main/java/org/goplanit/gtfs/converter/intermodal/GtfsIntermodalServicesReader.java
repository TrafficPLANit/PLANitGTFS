package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.gtfs.converter.GtfsCleanUpDiagnostics;
import org.goplanit.gtfs.converter.service.GtfsServicesReader;
import org.goplanit.gtfs.converter.service.GtfsServicesReaderSettings;
import org.goplanit.gtfs.converter.service.handler.GtfsServicesHandlerData;
import org.goplanit.network.MacroscopicNetwork;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.network.layer.service.ServiceNode;

import java.util.function.Function;

/**
 * Used only by {@link GtfsIntermodalReader}: the GTFS services reader as the first stage of the intermodal parse. It
 * records what its clean-up takes away into the intermodal reader's account, leaves its coverage report to the
 * intermodal reader, and keeps what the intermodal reader passes on to the later stages.
 * <p>
 * Why: the intermodal reader links the services reader to the zoning reader and the integrator, by the GTFS stop of
 * each service node and the distances the feed gives between stops. Only that link needs them, so they are kept here,
 * taken from the handler data once the main processing is done, rather than on the services reader. How the services
 * are read does not change.
 * </p>
 */
final class GtfsIntermodalServicesReader extends GtfsServicesReader {

  /** the distance each leg segment covers between its stops in the feed's unit, available once reading completed */
  private Function<ServiceLegSegment, Double> legSegmentToShapeDistTraveledMapping = legSegment -> null;

  /**
   * Constructor, the reader recording what its clean-up steps take away into the given account and leaving its
   * coverage report to the intermodal reader, which reports on every stage once they have run
   *
   * @param referenceNetwork the network the routed services are built upon
   * @param settings to use
   * @param cleanUpDiagnostics to record into, the account the later stages' clean-up records into as well
   */
  protected GtfsIntermodalServicesReader(
      MacroscopicNetwork referenceNetwork,
      GtfsServicesReaderSettings settings,
      GtfsCleanUpDiagnostics cleanUpDiagnostics) {
    super(referenceNetwork.getIdGroupingToken(), referenceNetwork, settings);
    suppressCoverageReport();
    recordCleanUpInto(cleanUpDiagnostics);
  }

  /**
   * Execute the actual parsing, then keep the distances the feed gives between stops
   *
   * @param fileHandlerData containing all data to track and resources needed to perform the processing
   */
  @Override
  protected void doMainProcessing(GtfsServicesHandlerData fileHandlerData) {
    super.doMainProcessing(fileHandlerData);
    this.legSegmentToShapeDistTraveledMapping = fileHandlerData.getLegSegmentToShapeDistTraveledMapping();
  }

  /**
   * Reading GTFS services creates PLANit service nodes based on GTFS stop ids. When these service nodes are later
   * linked to PLANit transfer zones (which in turn are associated with a GTFS stop), the mapping from service node to
   * its underlying GTFS stop must still be available. This function provides that mapping.
   * <p>
   *   For now the mapping is purely based on the external id. If that changes, this explicit function means the
   *   process flow itself need not change
   * </p>
   *
   * @return mapping from PLANit service node to underlying source GTFS stop id
   */
  protected Function<ServiceNode, String> getServiceNodeToGtfsStopIdMapping(){
    return GtfsServicesHandlerData.getServiceNodeToGtfsStopIdMapping();
  }

  /**
   * The distance each leg segment covers between its two stops, from the feed's {@code shape_dist_traveled}, for the
   * search of its path to tell a vehicle driving round a block from one turning at a stop. GTFS states no unit for it,
   * so the unit is yet to be inferred, see
   * {@link org.goplanit.gtfs.util.GtfsShapeDistTraveledUtils#createLegSegmentToShapeDistTraveledMetersMapping}
   *
   * @return mapping from leg segment to its distance in the unit of the feed, null for a leg segment the feed gives
   *         none for, and for every one before reading completed
   */
  protected Function<ServiceLegSegment, Double> getLegSegmentToShapeDistTraveledMapping(){
    return legSegmentToShapeDistTraveledMapping;
  }
}
