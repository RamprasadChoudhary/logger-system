package com.example.loggersystem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The built-in {@link MaskingRule}s, created by static factory methods (like {@code Comparator}
 * or {@code Collectors}). Every Pattern is compiled once: a Pattern is immutable and shared by all
 * threads; each call gets its own Matcher, which is not thread-safe.
 *
 * <p>Masking trades readability for safety. When unsure, the rules mask: an over-masked log line
 * costs a little debugging time, a leaked card number costs a breach.
 */
public final class MaskingRules {
	private static final Pattern EMAIL = Pattern.compile(
			"([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,})");
	/** Digit groups separated by single spaces or dashes: "4111 1111 1111 1111", "2026", "42". */
	private static final Pattern DIGIT_GROUPS = Pattern.compile("\\b\\d+(?:[ -]\\d+)*\\b");
	private static final Pattern ONE_GROUP = Pattern.compile("\\d+");
	private static final String[] DEFAULT_SECRET_KEYS =
			{"password", "passwd", "pwd", "secret", "token", "apikey", "api_key", "authorization"};

	private MaskingRules() {
	}

	/** Secrets, then card numbers, then emails. Secrets go first so "password=4111..." is hidden whole. */
	public static MaskingRule defaults() {
		return secrets(DEFAULT_SECRET_KEYS).andThen(cardNumbers()).andThen(emails());
	}

	/** "ram@example.com" becomes "r***@example.com": the domain stays, it helps debugging. */
	public static MaskingRule emails() {
		return text -> text.indexOf('@') < 0 // fast path: most messages have no '@' at all
				? text
				: EMAIL.matcher(text).replaceAll("$1***@$2");
	}

	/** "password=hunter2", "Password: hunter2", "\"token\":\"abc\"": the value becomes "***". */
	public static MaskingRule secrets(String... keys) {
		if (keys.length == 0) {
			throw new IllegalArgumentException("at least one key is required");
		}
		String alternatives = Arrays.stream(keys).map(Pattern::quote).collect(Collectors.joining("|"));
		Pattern secret = Pattern.compile(
				"(?i)\\b(" + alternatives + ")\\b(\"?\\s*[=:]\\s*)"
						// the value: a quoted string, or one word, including a "Bearer "/"Basic " scheme
						+ "(\"[^\"]*\"|(?:(?:Bearer|Basic)\\s+)?[^\\s,;&\"]+)");
		return text -> secret.matcher(text).replaceAll("$1$2***");
	}

	/** Any pattern of your own, e.g. a phone format for your country (Open-Closed). */
	public static MaskingRule regex(String regex, String replacement) {
		Pattern pattern = Pattern.compile(regex);
		Objects.requireNonNull(replacement, "replacement");
		return text -> pattern.matcher(text).replaceAll(replacement);
	}

	/**
	 * Card numbers that pass the Luhn checksum keep only their last 4 digits (PCI DSS); separators
	 * stay, so "4111 1111 1111 1111" becomes "**** **** **** 1111".
	 *
	 * <p>A plain regex is not enough: next to another number ("ref 2026 4111 1111 1111 1111") it grabs
	 * the wrong 16 digits, they fail Luhn, and the real card is skipped. So we find each run of digit
	 * groups and, from every group onwards, try the longest window that is a valid card.
	 */
	public static MaskingRule cardNumbers() {
		return MaskingRules::maskCardNumbers;
	}

	private static String maskCardNumbers(String text) {
		StringBuilder result = null;
		int copiedUpTo = 0;
		Matcher run = DIGIT_GROUPS.matcher(text);

		while (run.find()) {
			List<int[]> groups = groupsOf(text, run.start(), run.end());
			int first = 0;
			while (first < groups.size()) {
				int last = longestCardFrom(text, groups, first);
				if (last < 0) {
					first++;
					continue;
				}
				int start = groups.get(first)[0];
				int end = groups.get(last)[1];
				if (result == null) {
					result = new StringBuilder(text.length());
				}
				result.append(text, copiedUpTo, start).append(maskAllButLastFourDigits(text.substring(start, end)));
				copiedUpTo = end;
				first = last + 1;
			}
		}
		return result == null ? text : result.append(text, copiedUpTo, text.length()).toString();
	}

	/** [start, end) of every digit group inside one run. */
	private static List<int[]> groupsOf(String text, int runStart, int runEnd) {
		List<int[]> groups = new ArrayList<>();
		Matcher group = ONE_GROUP.matcher(text).region(runStart, runEnd);
		while (group.find()) {
			groups.add(new int[] {group.start(), group.end()});
		}
		return groups;
	}

	/** The last group of the longest card starting at {@code first}, or -1. */
	private static int longestCardFrom(String text, List<int[]> groups, int first) {
		for (int last = Math.min(groups.size() - 1, first + 3); last >= first; last--) {
			if (isCard(text, groups, first, last)) {
				return last;
			}
		}
		return -1;
	}

	/** Written as one block of 13-19 digits, or as 3-4 groups of 4-6 digits; and passes Luhn. */
	private static boolean isCard(String text, List<int[]> groups, int first, int last) {
		int groupCount = last - first + 1;
		if (groupCount == 2) {
			return false;
		}
		StringBuilder digits = new StringBuilder();
		for (int index = first; index <= last; index++) {
			int[] group = groups.get(index);
			int length = group[1] - group[0];
			if (groupCount > 1 && (length < 4 || length > 6)) {
				return false;
			}
			digits.append(text, group[0], group[1]);
		}
		return digits.length() >= 13 && digits.length() <= 19 && passesLuhn(digits);
	}

	private static String maskAllButLastFourDigits(String card) {
		char[] chars = card.toCharArray();
		int digitsSeen = 0;
		for (int index = chars.length - 1; index >= 0; index--) {
			if (Character.isDigit(chars[index]) && ++digitsSeen > 4) {
				chars[index] = '*';
			}
		}
		return new String(chars);
	}

	/**
	 * The Luhn checksum, which every real card number passes: from the right, double every second
	 * digit (minus 9 if above 9), and the total must end in 0. It catches typos, and here it keeps
	 * random 16-digit ids readable: only 1 in 10 of them passes by chance.
	 */
	static boolean passesLuhn(CharSequence digits) {
		int sum = 0;
		boolean doubleIt = false;
		for (int index = digits.length() - 1; index >= 0; index--) {
			int digit = digits.charAt(index) - '0';
			if (doubleIt) {
				digit *= 2;
				if (digit > 9) {
					digit -= 9;
				}
			}
			sum += digit;
			doubleIt = !doubleIt;
		}
		return sum % 10 == 0;
	}
}
