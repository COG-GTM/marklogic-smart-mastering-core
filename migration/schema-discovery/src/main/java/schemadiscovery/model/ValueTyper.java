package schemadiscovery.model;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Infers the logical type that a lexical value could carry. Inference only: nothing is converted. */
public final class ValueTyper {

  public static final String INTEGER = "integer";
  public static final String DECIMAL = "decimal";
  public static final String BOOLEAN = "boolean";
  public static final String DATE = "date";
  public static final String DATETIME = "dateTime";
  public static final String STRING = "string";
  public static final String TEXT = "text";

  public static final String ISO_DATE = "yyyy-MM-dd";
  public static final String BASIC_DATE = "yyyyMMdd";
  public static final String DAY_MONTHNAME_YEAR = "d MMM yyyy";
  public static final String SLASH = "slash";

  /** A string is treated as free text from this many words. */
  public static final int FREE_TEXT_MIN_WORDS = 6;

  public record Typed(String logicalType, String format) {}

  public enum SlashOrder { MONTH_FIRST, DAY_FIRST, AMBIGUOUS, INVALID }

  private static final Pattern INT = Pattern.compile("-?(0|[1-9]\\d*)");
  private static final Pattern DEC = Pattern.compile("-?(0|[1-9]\\d*)\\.\\d+");
  private static final Pattern ISO = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
  private static final Pattern BASIC = Pattern.compile("(19|20)\\d{6}");
  private static final Pattern SLASHED = Pattern.compile("(\\d{1,2})/(\\d{1,2})/(\\d{4})");
  private static final Pattern DMY_NAME = Pattern.compile("\\d{1,2} [A-Za-z]{3} \\d{4}");
  private static final DateTimeFormatter BASIC_FMT =
      DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);
  private static final DateTimeFormatter DMY_NAME_FMT = new DateTimeFormatterBuilder()
      .parseCaseInsensitive().appendPattern("d MMM uuuu").toFormatter(Locale.ENGLISH)
      .withResolverStyle(ResolverStyle.STRICT);

  private ValueTyper() {}

  public static Typed type(String raw) {
    String s = raw.strip();
    if (INT.matcher(s).matches()) {
      return parseDate(s, BASIC_DATE).isPresent() ? new Typed(DATE, BASIC_DATE) : new Typed(INTEGER, null);
    }
    if (DEC.matcher(s).matches()) {
      return new Typed(DECIMAL, null);
    }
    if (s.equals("true") || s.equals("false")) {
      return new Typed(BOOLEAN, null);
    }
    for (String f : new String[] {ISO_DATE, DAY_MONTHNAME_YEAR}) {
      if (parseDate(s, f).isPresent()) {
        return new Typed(DATE, f);
      }
    }
    if (slashOrder(s) != SlashOrder.INVALID) {
      return new Typed(DATE, SLASH);
    }
    if (s.length() >= 19 && s.charAt(10) == 'T') {
      try {
        OffsetDateTime.parse(s);
        return new Typed(DATETIME, "ISO-8601 offset");
      } catch (RuntimeException e) {
        // not a timestamp
      }
    }
    return new Typed(s.split("\\s+").length >= FREE_TEXT_MIN_WORDS ? TEXT : STRING, null);
  }

  /** Strict parse of one named date format. */
  public static Optional<LocalDate> parseDate(String raw, String format) {
    String s = raw.strip();
    try {
      switch (format) {
        case ISO_DATE:
          return ISO.matcher(s).matches() ? Optional.of(LocalDate.parse(s)) : Optional.empty();
        case BASIC_DATE:
          return BASIC.matcher(s).matches() ? Optional.of(LocalDate.parse(s, BASIC_FMT)) : Optional.empty();
        case DAY_MONTHNAME_YEAR:
          return DMY_NAME.matcher(s).matches() ? Optional.of(LocalDate.parse(s, DMY_NAME_FMT)) : Optional.empty();
        default:
          return Optional.empty();
      }
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  public static SlashOrder slashOrder(String raw) {
    Matcher m = SLASHED.matcher(raw.strip());
    if (!m.matches()) {
      return SlashOrder.INVALID;
    }
    int a = Integer.parseInt(m.group(1));
    int b = Integer.parseInt(m.group(2));
    int y = Integer.parseInt(m.group(3));
    boolean monthFirst = valid(y, a, b);
    boolean dayFirst = valid(y, b, a);
    if (monthFirst && dayFirst) {
      return a == b ? SlashOrder.MONTH_FIRST : SlashOrder.AMBIGUOUS;
    }
    return monthFirst ? SlashOrder.MONTH_FIRST : dayFirst ? SlashOrder.DAY_FIRST : SlashOrder.INVALID;
  }

  /** Parses a slash date only when exactly one day/month order yields a valid date. */
  public static Optional<LocalDate> parseUnambiguousSlash(String raw) {
    Matcher m = SLASHED.matcher(raw.strip());
    SlashOrder order = slashOrder(raw);
    if (!m.matches() || order == SlashOrder.INVALID || order == SlashOrder.AMBIGUOUS) {
      return Optional.empty();
    }
    int a = Integer.parseInt(m.group(1));
    int b = Integer.parseInt(m.group(2));
    int y = Integer.parseInt(m.group(3));
    return Optional.of(order == SlashOrder.MONTH_FIRST ? LocalDate.of(y, a, b) : LocalDate.of(y, b, a));
  }

  private static boolean valid(int year, int month, int day) {
    try {
      LocalDate.of(year, month, day);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  /** Generalised shape of a value: digits become 9, letters A, runs are counted, e.g. "A(2)-9(4)". */
  public static String shape(String raw) {
    StringBuilder out = new StringBuilder();
    char prev = 0;
    int run = 0;
    String s = raw.strip();
    for (int i = 0; i <= s.length(); i++) {
      char c = i < s.length() ? classOf(s.charAt(i)) : 0;
      if (c == prev) {
        run++;
        continue;
      }
      if (prev != 0) {
        out.append(prev);
        if (run > 1) {
          out.append('(').append(run).append(')');
        }
      }
      prev = c;
      run = 1;
    }
    return out.toString();
  }

  private static char classOf(char c) {
    if (Character.isDigit(c)) {
      return '9';
    }
    if (Character.isLetter(c)) {
      return 'A';
    }
    return Character.isWhitespace(c) ? '_' : c;
  }
}
