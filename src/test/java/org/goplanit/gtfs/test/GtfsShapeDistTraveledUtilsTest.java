package org.goplanit.gtfs.test;

import org.goplanit.gtfs.util.GtfsShapeDistTraveledUtils;
import org.goplanit.utils.unit.Unit;
import org.goplanit.utils.unit.UnitType;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests the GTFS {@code shape_dist_traveled} utilities: the unit a feed gives its {@code shape_dist_traveled} in, told
 * from how much further than the straight line between consecutive stops its vehicles travel
 *
 * @author markr
 */
public class GtfsShapeDistTraveledUtilsTest {

  /**
   * Ratios of distance travelled to straight-line distance in meters, as a feed in another unit gives them
   *
   * @param feedUnit unit of the feed
   * @param ratiosInMeters the ratios in meters per meter
   * @return the ratios in the feed's unit per meter
   */
  private static List<Double> inUnit(Unit feedUnit, double... ratiosInMeters) {
    return Arrays.stream(ratiosInMeters)
        .map(ratio -> Unit.METER.convertTo(feedUnit, ratio))
        .boxed()
        .collect(Collectors.toList());
  }

  /**
   * The ratios of the TfNSW feed (median 1.136) and of the Victorian feed (median 1.023) are told as meters, and the
   * same ratios given in kilometres, miles and feet as their unit
   */
  @Test
  public void shapeDistTraveledUnitToldFromTheMedianRatio() {
    var sydney = new double[]{1.0, 1.02, 1.136, 1.34, 2.0};
    var victoria = new double[]{0.997, 1.0, 1.023, 1.2, 1.58};

    assertEquals(UnitType.METER, GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(inUnit(Unit.METER, sydney)));
    assertEquals(UnitType.METER, GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(inUnit(Unit.METER, victoria)));
    assertEquals(UnitType.KM, GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(inUnit(Unit.KM, sydney)));
    assertEquals(UnitType.MILE, GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(inUnit(Unit.MILE, sydney)));
    assertEquals(UnitType.MILE, GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(inUnit(Unit.MILE, victoria)));
    assertEquals(UnitType.FOOT, GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(inUnit(Unit.FOOT, sydney)));
  }

  /** A median outside the band in every unit, and no ratios at all, give no unit */
  @Test
  public void shapeDistTraveledUnitNotToldOutsideTheBand() {
    assertNull(GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(List.of(1.9, 2.0, 2.1)));
    assertNull(GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(List.of(0.5)));
    assertNull(GtfsShapeDistTraveledUtils.findShapeDistTraveledUnit(List.of()));
  }
}
