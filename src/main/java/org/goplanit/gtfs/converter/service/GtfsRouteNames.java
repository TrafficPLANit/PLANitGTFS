package org.goplanit.gtfs.converter.service;

import org.goplanit.utils.exceptions.ExceptionUtils;
import org.goplanit.utils.misc.StringUtils;

import java.util.Comparator;
import java.util.Objects;

/**
 * The short name and long name by which the services settings give GTFS routes, either of which may be left out
 * <p>
 * It lets the settings give a route as the feed names it, by its short name, long name or both, so a user need not know
 * how the routed services made from routes are named. A name left out matches any: the short name 431 alone matches
 * both routes 431 of the Sydney feed, together with the long name City Martin Place to Glebe Point only the one. At
 * least one name is given
 * </p>
 *
 * @author markr
 */
public final class GtfsRouteNames implements Comparable<GtfsRouteNames> {

  /** the order of route names: by short name, then by long name, a name left out first */
  private static final Comparator<GtfsRouteNames> ORDER =
      Comparator.comparing(GtfsRouteNames::getShortName, Comparator.nullsFirst(Comparator.naturalOrder()))
          .thenComparing(GtfsRouteNames::getLongName, Comparator.nullsFirst(Comparator.naturalOrder()));

  /** the short name, null when left out */
  private final String shortName;

  /** the long name, null when left out */
  private final String longName;

  /**
   * Constructor
   *
   * @param shortName of the routes, null when left out
   * @param longName of the routes, null when left out
   */
  private GtfsRouteNames(String shortName, String longName) {
    this.shortName = shortName;
    this.longName = longName;
  }

  /**
   * Route names, a name not given or blank left out
   *
   * @param shortName of the routes, null to match any
   * @param longName of the routes, null to match any
   * @return the route names
   * @throws IllegalArgumentException when neither name is given
   */
  public static GtfsRouteNames of(String shortName, String longName) {
    var givenShortName = StringUtils.isNullOrBlank(shortName) ? null : shortName;
    var givenLongName = StringUtils.isNullOrBlank(longName) ? null : longName;
    ExceptionUtils.throwIllegalArgumentIf(givenShortName == null && givenLongName == null,
        "A GTFS route is given by its short name, long name or both");
    return new GtfsRouteNames(givenShortName, givenLongName);
  }

  /**
   * The short name
   *
   * @return the short name, null when left out
   */
  public String getShortName() {
    return shortName;
  }

  /**
   * The long name
   *
   * @return the long name, null when left out
   */
  public String getLongName() {
    return longName;
  }

  /**
   * Verify whether a route of the names given matches, a name left out here matching any
   *
   * @param routeShortName of the route, null when it has none
   * @param routeLongName of the route, null when it has none
   * @return true when it matches, false otherwise
   */
  public boolean matches(String routeShortName, String routeLongName) {
    return (shortName == null || shortName.equals(routeShortName)) &&
        (longName == null || longName.equals(routeLongName));
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public int compareTo(GtfsRouteNames other) {
    return ORDER.compare(this, other);
  }

  /**
   * Equal when both names are, a name left out equal only to a name left out
   *
   * @param other to compare with
   * @return true when equal, false otherwise
   */
  @Override
  public boolean equals(Object other) {
    if (this == other) {
      return true;
    }
    if (!(other instanceof GtfsRouteNames)) {
      return false;
    }
    var otherNames = (GtfsRouteNames) other;
    return Objects.equals(shortName, otherNames.shortName) && Objects.equals(longName, otherNames.longName);
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public int hashCode() {
    return Objects.hash(shortName, longName);
  }

  /**
   * The names as a sentence, a long name in double quotes, such as
   * {@code short name 431, long name "City Martin Place to Glebe Point"} or {@code short name 431, any long name}
   *
   * @return the names
   */
  @Override
  public String toString() {
    return (shortName == null ? "any short name" : "short name " + shortName) + ", " +
        (longName == null ? "any long name" : "long name \"" + longName + "\"");
  }
}
