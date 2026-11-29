import 'package:flutter_test/flutter_test.dart';
import 'package:yft_android_utils/src/markdown_editor/markdown_links.dart';

void main() {
  group('slugifyHeading', () {
    test('lowercases and replaces spaces with hyphens', () {
      expect(slugifyHeading('Getting Started'), 'getting-started');
    });

    test('removes punctuation while preserving hyphens and underscores', () {
      expect(slugifyHeading("What's New? (v2.0)"), 'whats-new-v20');
      expect(slugifyHeading('foo_bar-baz'), 'foo_bar-baz');
    });

    test('preserves consecutive hyphens like GitHub', () {
      expect(slugifyHeading('A & B'), 'a--b');
    });

    test('preserves unicode letters', () {
      expect(slugifyHeading('Café Menu'), 'café-menu');
    });
  });

  group('parseMarkdownLink', () {
    test('parses anchor links and normalizes them', () {
      expect(
        parseMarkdownLink('#getting-started'),
        isA<AnchorLink>().having((l) => l.anchor, 'anchor', 'getting-started'),
      );
      expect(
        parseMarkdownLink('#Getting%20Started'),
        isA<AnchorLink>().having((l) => l.anchor, 'anchor', 'getting-started'),
      );
      expect(
        parseMarkdownLink('  #Section-1  '),
        isA<AnchorLink>().having((l) => l.anchor, 'anchor', 'section-1'),
      );
    });

    test('parses supported external links', () {
      for (final url in [
        'https://example.com/docs?q=1',
        'http://example.com',
        'mailto:user@example.com',
        'tel:+15551234',
      ]) {
        expect(
          parseMarkdownLink(url),
          isA<ExternalLink>().having((l) => l.uri.toString(), 'uri', url),
        );
      }
    });

    test('treats empty, relative, and unsupported links as unsupported', () {
      for (final href in [
        null,
        '',
        '   ',
        'other.md',
        './sub/notes.md',
        'javascript:alert(1)',
        'file:///etc/passwd',
      ]) {
        expect(parseMarkdownLink(href), isA<UnsupportedLink>());
      }
    });
  });

  group('HeadingAnchorRegistry', () {
    test('deduplicates repeated headings and resets between renders', () {
      final registry = HeadingAnchorRegistry();
      registry.register('Section');
      registry.register('Section');
      registry.register('Section');

      expect(registry.slugs, ['section', 'section-1', 'section-2']);

      registry.reset();
      expect(registry.slugs, isEmpty);

      registry.register('Section');
      expect(registry.slugs, ['section']);
    });
  });

  group('findMarkdownLinks', () {
    test('finds inline external and anchor links', () {
      const text =
          'See [Docs](https://example.com/docs) and [Top](#getting-started).';
      final links = findMarkdownLinks(text);

      expect(links, hasLength(2));
      expect(
        text.substring(links[0].start, links[0].end),
        '[Docs](https://example.com/docs)',
      );
      expect(links[0].href, 'https://example.com/docs');
      expect(links[0].target, isA<ExternalLink>());

      expect(
        text.substring(links[1].start, links[1].end),
        '[Top](#getting-started)',
      );
      expect(links[1].href, '#getting-started');
      expect(
        links[1].target,
        isA<AnchorLink>().having((l) => l.anchor, 'anchor', 'getting-started'),
      );
    });

    test('finds angle-bracket autolinks and bare URLs', () {
      const text =
          'Visit <https://example.com> or https://example.org/path_(v2). Mail <mailto:a@b.com>.';
      final links = findMarkdownLinks(text);

      expect(links.map((l) => l.href), [
        'https://example.com',
        'https://example.org/path_(v2)',
        'mailto:a@b.com',
      ]);
      expect(
        text.substring(links[1].start, links[1].end),
        'https://example.org/path_(v2)',
      );
    });

    test('supports inline links with titles and balanced parentheses', () {
      const text = '[Wiki](https://en.wikipedia.org/wiki/Foo_(bar) "Title")';
      final links = findMarkdownLinks(text);

      expect(links, hasLength(1));
      expect(links[0].href, 'https://en.wikipedia.org/wiki/Foo_(bar)');
    });

    test(
      'ignores code spans, fenced code blocks, images, and unsupported links',
      () {
        const text = '''
`[Code](https://example.com)`
![Image](https://example.com/img.png)
[Relative](other.md)
```
[Fenced](https://example.com)
https://example.com/fenced
```
[Real](https://example.com/real)
''';
        final links = findMarkdownLinks(text);

        expect(links, hasLength(1));
        expect(links[0].href, 'https://example.com/real');
      },
    );
  });
}
