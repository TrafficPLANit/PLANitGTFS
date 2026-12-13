package org.goplanit.gtfs.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.goplanit.network.ServiceNetwork;
import org.goplanit.utils.geo.PlanitJtsCrsUtils;
import org.goplanit.utils.misc.StringUtils;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.network.layer.service.ServiceNode;
import org.goplanit.utils.unit.Unit;
import org.goplanit.utils.unit.UnitType;
import org.goplanit.utils.zoning.TransferZone;

/**
 * Utilities for the distances a GTFS feed gives between stops in {@code shape_dist_traveled}: reading them, finding
 * their unit, and converting them to meters per leg segment
 * <p>
 * Why: GTFS states no unit for {@code shape_dist_traveled}, each feed picking its own without saying which, while a
 * distance between stops is only of use compared with a length in the network. So the unit is inferred from where the
 * stops are before the distances are used, for example by the search of a leg's path to tell a bus driving round a
 * block from one turning back at a stop.
 * </p>
 */
public class GtfsShapeDistTraveledUtils {

  /** the logger to use */
  private static final Logger LOGGER = Logger.getLogger(GtfsShapeDistTraveledUtils.class.getCanonicalName());

  /**
   * least distance the vehicles of a feed travel between consecutive stops per meter of straight line between them, at
   * the median, for a unit of {@code shape_dist_traveled} to be taken
   */
  private static final double MIN_MEDIAN_SHAPE_DIST_TRAVELED_PER_STRAIGHT_METER = 0.9;

  /** the most such distance, not included */
  private static final double MAX_MEDIAN_SHAPE_DIST_TRAVELED_PER_STRAIGHT_METER = 1.4;

  /** the distance unit types a feed may give {@code shape_dist_traveled} in */
  private static final List<UnitType> SHAPE_DIST_TRAVELED_UNIT_TYPES =
      List.of(UnitType.METER, UnitType.KM, UnitType.MILE, UnitType.FOOT);

  /** Default constructor */
  public GtfsShapeDistTraveledUtils(){
  }

  /**
   * Parse a GTFS {@code shape_dist_traveled}, an optional number, as a number
   *
   * @param shapeDistTraveled to parse
   * @return the number, null when it is null, blank or not a number
   */
  public static Double parseShapeDistTraveled(String shapeDistTraveled) {
    if(StringUtils.isNullOrBlank(shapeDistTraveled)){
      return null;
    }
    try {
      return Double.valueOf(shapeDistTraveled);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /**
   * Find the distance unit a GTFS feed gives {@code shape_dist_traveled} in: the one in which its vehicles travel,
   * at the median over pairs of consecutive stops, from 0.9 up to, not including, 1.4 times the straight-line distance
   * between the stops
   * <p>
   * GTFS states no unit for {@code shape_dist_traveled}: each feed picks its own without saying which, while a distance
   * between stops is only of use compared with a length, so the unit is inferred here. Feeds in meters have shown a
   * median ratio of 1.02 to 1.14, well inside the band. The band is narrower than any two of meters, kilometres, miles
   * and feet are apart, a mile being 1.609 km and a meter 3.28 feet, so a feed fits one unit at most: read in another
   * unit its median falls outside. A feed fitting none is better left unread than read in the wrong unit.
   * </p>
   *
   * @param shapeDistTraveledPerMeterOfStraightLine per pair of consecutive stops, the difference of their
   *        {@code shape_dist_traveled} in the feed's unit divided by the straight-line distance between them in meters
   * @return the distance unit type, null when there are no ratios or their median fits no unit
   */
  public static UnitType findShapeDistTraveledUnit(Collection<Double> shapeDistTraveledPerMeterOfStraightLine) {
    if (shapeDistTraveledPerMeterOfStraightLine.isEmpty()) {
      return null;
    }
    var sorted = shapeDistTraveledPerMeterOfStraightLine.stream().sorted().collect(Collectors.toList());
    int middle = sorted.size() / 2;
    double median = sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    for (var unitType : SHAPE_DIST_TRAVELED_UNIT_TYPES) {
      double metersPerStraightMeter = Unit.of(unitType).convertTo(Unit.METER, median);
      if (metersPerStraightMeter >= MIN_MEDIAN_SHAPE_DIST_TRAVELED_PER_STRAIGHT_METER &&
          metersPerStraightMeter < MAX_MEDIAN_SHAPE_DIST_TRAVELED_PER_STRAIGHT_METER) {
        return unitType;
      }
    }
    LOGGER.warning(String.format("Unit of GTFS shape_dist_traveled not found: its median of %.4f per meter of " +
        "straight line between stops fits none of meters, kilometres, miles and feet, so the distances between stops " +
        "are not used", median));
    return null;
  }

  /**
   * The distance each leg segment of a service network covers between its two stops, in meters, from the distances in
   * the feed's own unit. GTFS states no unit for {@code shape_dist_traveled}, so the unit is inferred by
   * {@link #findShapeDistTraveledUnit(Collection)} from the leg segments' distances against the straight line between
   * the transfer zones of their stops
   * <p>
   * From here on the distances are in meters whatever the feed's unit, so the search of a leg segment's path compares
   * them with its lengths directly. A feed whose unit is not found gives no distances rather than wrong ones.
   * </p>
   *
   * @param serviceNetwork whose leg segments to consider
   * @param legSegmentToShapeDistTraveled distance in the feed's unit, null where the feed gives none
   * @param serviceNodeToGtfsStopId the GTFS stop of a service node
   * @param gtfsStopIdToTransferZone the transfer zone of a GTFS stop, null where it has none
   * @param geoUtils to measure the straight line between transfer zones with, in their coordinate reference system
   * @return distance in meters per leg segment, null where the feed gives none or its unit is not found
   */
  public static Function<ServiceLegSegment, Double> createLegSegmentToShapeDistTraveledMetersMapping(
      final ServiceNetwork serviceNetwork,
      final Function<ServiceLegSegment, Double> legSegmentToShapeDistTraveled,
      final Function<ServiceNode, String> serviceNodeToGtfsStopId,
      final Function<String, TransferZone> gtfsStopIdToTransferZone,
      final PlanitJtsCrsUtils geoUtils) {
    var shapeDistTraveledPerMeterOfStraightLine = new ArrayList<Double>();
    for (var layer : serviceNetwork.getTransportLayers()) {
      for (var legSegment : layer.getLegSegments()) {
        var shapeDistTraveled = legSegmentToShapeDistTraveled.apply(legSegment);
        var upstreamZone = gtfsStopIdToTransferZone.apply(
            serviceNodeToGtfsStopId.apply(legSegment.getUpstreamServiceNode()));
        var downstreamZone = gtfsStopIdToTransferZone.apply(
            serviceNodeToGtfsStopId.apply(legSegment.getDownstreamServiceNode()));
        if (shapeDistTraveled == null || upstreamZone == null || downstreamZone == null ||
            upstreamZone.getGeometryCentreOrCentroidPosition() == null ||
            downstreamZone.getGeometryCentreOrCentroidPosition() == null) {
          continue;
        }
        double straightLineMeters = geoUtils.getDistanceInMetres(
            upstreamZone.getGeometryCentreOrCentroidPosition(), downstreamZone.getGeometryCentreOrCentroidPosition());
        if (straightLineMeters > 0) {
          shapeDistTraveledPerMeterOfStraightLine.add(shapeDistTraveled / straightLineMeters);
        }
      }
    }

    var unitType = findShapeDistTraveledUnit(shapeDistTraveledPerMeterOfStraightLine);
    if (unitType == null) {
      /* no usable distances: a vehicle that would turn back at the stop it leaves drives round, the U-turn fallback */
      LOGGER.warning(String.format("GTFS shape_dist_traveled absent or in no known unit (%d leg segments with a "
          + "value), relying on the fallback for U-turns: a vehicle that would turn back at the stop it leaves drives "
          + "round where it can", shapeDistTraveledPerMeterOfStraightLine.size()));
      return legSegment -> null;
    }
    LOGGER.info(String.format("GTFS shape_dist_traveled found to be in %s, from %d leg segments",
        unitType, shapeDistTraveledPerMeterOfStraightLine.size()));
    double metersPerUnit = Unit.of(unitType).convertTo(Unit.METER, 1);
    return legSegment -> {
      var shapeDistTraveled = legSegmentToShapeDistTraveled.apply(legSegment);
      return shapeDistTraveled == null ? null : shapeDistTraveled * metersPerUnit;
    };
  }
}
