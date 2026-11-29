import 'package:flutter/widgets.dart';

const _supportedExternalSchemes = {'http', 'https', 'mailto', 'tel'};

/// A parsed target from a markdown link's `href`.
sealed class MarkdownLinkTarget {
  const MarkdownLinkTarget();
}

/// An in-document heading anchor link, such as `#getting-started`.
final class AnchorLink extends MarkdownLinkTarget {
  const AnchorLink(this.anchor);

  /// Normalized heading slug without the leading `#`.
  final String anchor;
}

/// An external URI link, such as `https://example.com`.
final class ExternalLink extends MarkdownLinkTarget {
  const ExternalLink(this.uri);

  final Uri uri;
}

/// A link that is empty, relative, or uses an unsupported scheme.
final class UnsupportedLink extends MarkdownLinkTarget {
  const UnsupportedLink(this.href);

  final String href;
}

/// Classifies a markdown link [href] into an [AnchorLink], [ExternalLink], or
/// [UnsupportedLink].
MarkdownLinkTarget parseMarkdownLink(String? href) {
  final trimmed = href?.trim() ?? '';
  if (trimmed.isEmpty) {
    return const UnsupportedLink('');
  }
  if (trimmed.startsWith('#')) {
    final raw = trimmed.substring(1);
    final decoded = _decodeUriComponent(raw);
    return AnchorLink(slugifyHeading(decoded));
  }
  final uri = Uri.tryParse(trimmed);
  if (uri != null &&
      uri.hasScheme &&
      _supportedExternalSchemes.contains(uri.scheme.toLowerCase())) {
    return ExternalLink(uri);
  }
  return UnsupportedLink(trimmed);
}

String _decodeUriComponent(String value) {
  try {
    return Uri.decodeComponent(value);
  } on ArgumentError {
    return value;
  }
}

final _nonSlugCharacters = RegExp(r'[^\p{L}\p{N} \-_]', unicode: true);

/// Converts a markdown heading's text into a GitHub-style anchor slug.
String slugifyHeading(String text) =>
    text.toLowerCase().replaceAll(_nonSlugCharacters, '').replaceAll(' ', '-');

/// Returns a unique slug based on [base] not yet present in [usedSlugs],
/// appending `-1`, `-2`, ... for duplicates, and records it in [usedSlugs].
String deduplicateSlug(String base, Set<String> usedSlugs) {
  var slug = base;
  var suffix = 1;
  while (!usedSlugs.add(slug)) {
    slug = '$base-$suffix';
    suffix++;
  }
  return slug;
}

/// Tracks [GlobalKey]s for rendered markdown headings, keyed by their
/// deduplicated anchor slugs.
class HeadingAnchorRegistry {
  final Map<String, GlobalKey> _keys = {};

  /// Clears registered headings before a new render pass.
  void reset() => _keys.clear();

  /// Registers [headingText] and returns a [GlobalKey] for its widget.
  ///
  /// Duplicate headings receive `-1`, `-2`, ... suffixes matching GitHub's
  /// anchor convention.
  GlobalKey register(String headingText) {
    final used = _keys.keys.toSet();
    final slug = deduplicateSlug(slugifyHeading(headingText), used);
    return _keys[slug] = GlobalKey();
  }

  /// Returns the [BuildContext] for the heading matching [anchor], or null if
  /// no such heading is currently mounted.
  BuildContext? contextFor(String anchor) => _keys[anchor]?.currentContext;

  /// The registered slugs in document order, exposed for testing.
  Iterable<String> get slugs => _keys.keys;
}

/// A markdown link span located in raw editor text.
@immutable
class MarkdownTextLink {
  const MarkdownTextLink({
    required this.start,
    required this.end,
    required this.href,
    required this.target,
  });

  /// Inclusive start character offset in the source text.
  final int start;

  /// Exclusive end character offset in the source text.
  final int end;

  /// Raw link destination string.
  final String href;

  /// Classified target for [href].
  final MarkdownLinkTarget target;
}

final _fencePattern = RegExp(r'^[ ]{0,3}(`{3,}|~{3,})');
final _trailingUrlPunctuation = RegExp(r'[.,;:!?]+$');
final _linkScanPattern = RegExp(
  r'`[^`\r\n]+`'
  r'|!\[[^\]\r\n]*\]\([^)\r\n]*\)'
  r'|(?<!\\)\[[^\]\r\n]+\]\((?:<([^>\r\n]+)>|((?:[^\s()]+|\([^\s()]*\))+))(?:\s+(?:"[^"\r\n]*"|'
  r"'[^'\r\n]*'))?\)"
  r'|<((?:https?://|mailto:|tel:)[^>\s]+)>'
  r'|(?<![\w/])(https?://[^\s<>\[\]()]+(?:\([^\s<>\[\]()]*\)[^\s<>\[\]()]*)*)',
  caseSensitive: false,
);

/// Finds clickable markdown links (`[text](href)`, `<url>`, and bare
/// `http`/`https` URLs) in raw [markdown], ignoring fenced code blocks,
/// inline code spans, and image links.
List<MarkdownTextLink> findMarkdownLinks(String markdown) {
  if (markdown.isEmpty) return const [];
  final links = <MarkdownTextLink>[];
  String? activeFenceChar;
  var activeFenceLength = 0;
  var offset = 0;

  for (final rawLine in markdown.split('\n')) {
    final line = rawLine.endsWith('\r')
        ? rawLine.substring(0, rawLine.length - 1)
        : rawLine;

    final fenceMatch = _fencePattern.firstMatch(line);
    if (fenceMatch != null) {
      final marker = fenceMatch.group(1)!;
      final fenceChar = marker[0];
      if (activeFenceChar == null) {
        activeFenceChar = fenceChar;
        activeFenceLength = marker.length;
      } else if (fenceChar == activeFenceChar &&
          marker.length >= activeFenceLength &&
          line.substring(fenceMatch.end).trim().isEmpty) {
        activeFenceChar = null;
        activeFenceLength = 0;
      }
      offset += rawLine.length + 1;
      continue;
    }

    if (activeFenceChar == null) {
      for (final match in _linkScanPattern.allMatches(line)) {
        final inlineDest = match.group(1) ?? match.group(2);
        final angleDest = match.group(3);
        final bareUrl = match.group(4);

        String? href;
        final start = offset + match.start;
        var end = offset + match.end;

        if (inlineDest != null) {
          href = inlineDest;
        } else if (angleDest != null) {
          href = angleDest;
        } else if (bareUrl != null) {
          final trimmed = bareUrl.replaceFirst(_trailingUrlPunctuation, '');
          if (trimmed.isEmpty) continue;
          href = trimmed;
          end = start + trimmed.length;
        }

        if (href == null) continue;
        final target = parseMarkdownLink(href);
        if (target is UnsupportedLink) continue;
        links.add(
          MarkdownTextLink(start: start, end: end, href: href, target: target),
        );
      }
    }

    offset += rawLine.length + 1;
  }

  return links;
}

/// Returns the clickable [MarkdownTextLink] containing character [offset], or
/// `null` if [offset] does not fall inside a link.
MarkdownTextLink? markdownLinkAtOffset(String markdown, int offset) {
  if (offset < 0 || offset >= markdown.length) return null;
  for (final link in findMarkdownLinks(markdown)) {
    if (offset >= link.start && offset < link.end) {
      return link;
    }
  }
  return null;
}
