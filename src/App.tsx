import { CheckCircle2, Disc3, Layers, ListMusic, Radio, ShieldCheck, Zap } from 'lucide-react';

const updatedAreas = [
  {
    icon: ListMusic,
    title: 'Unified Queue & Coordinator',
    summary:
      'Single service-owned queue state with stable item IDs, canonical URI deduplication, user vs autoplay separation, and exact derived counts.',
  },
  {
    icon: Disc3,
    title: 'Redesigned Queue Sheet',
    summary:
      'Bottom-sheet UI with smooth vertical drag-and-drop reordering, haptic ticks, live state tracking during drags, and swipe-to-delete visible only while swiping.',
  },
  {
    icon: Radio,
    title: 'Balanced Music-Only Filtering',
    summary:
      'Search and recommendations filter out Shorts, livestreams, podcasts, interviews, reactions, and long mixes (>15 min) while preserving songs and official audio.',
  },
  {
    icon: Zap,
    title: 'Progressive Streaming & Caching',
    summary:
      'Removed the blocking Range probe and 30-track eager resolution loops. Tuned load control for fast startup, lazy 1-track preload, LRU header cache, and Piped cooldowns.',
  },
  {
    icon: ShieldCheck,
    title: 'Service Lifecycle & MediaSession',
    summary:
      'Consolidated listener, ForwardingPlayer transport routing, distinct Repeat Off/All/One notification icons, singleton audio cache, and metadata-only restart restore.',
  },
  {
    icon: Layers,
    title: 'Compose & Unit Test Coverage',
    summary:
      'Leaf-scoped progress polling, volume broadcast receiver, smart download refresh, off-main-thread file import, tap-to-seek lyrics, and JUnit tests for core logic.',
  },
];

const unitTestSuites = [
  { name: 'QueueReducerTest.kt', focus: 'Replace, insert, dedup, cap, remove, move, clear, repeat' },
  { name: 'MusicFilterTest.kt', focus: 'Balanced music filtering and LRU TTL cache eviction' },
  { name: 'LyricParserTest.kt', focus: 'Synced LRC timestamp parsing and binary-search lookup' },
];

export default function App() {
  return (
    <div className="min-h-screen bg-[var(--auralis-bg)] text-[var(--auralis-text)]">
      <div className="mx-auto max-w-4xl px-6 py-12 md:py-16">
        <header className="flex flex-col gap-6 border-b border-[var(--auralis-border)] pb-8 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-center gap-4">
            <img
              src="/auralis-logo.webp"
              alt="Auralis logo"
              className="h-14 w-14 rounded-2xl bg-white object-contain p-1"
            />
            <div>
              <h1 className="text-2xl font-bold tracking-tight text-white">Auralis</h1>
              <p className="text-sm text-[var(--auralis-muted)]">
                Android Kotlin codebase · v0.3.3 · Audit &amp; queue redesign
              </p>
            </div>
          </div>
          <a
            href="https://github.com/vansh12125/Auralis-Android"
            target="_blank"
            rel="noreferrer"
            className="inline-flex items-center justify-center rounded-xl bg-[var(--auralis-accent)] px-4 py-2 text-sm font-semibold text-[var(--auralis-on-primary)] transition-opacity hover:opacity-90 whitespace-nowrap shrink-0"
          >
            View Repository
          </a>
        </header>

        <section className="mt-8 rounded-2xl border border-[var(--auralis-border)] bg-[var(--auralis-surface)] p-5">
          <p className="text-sm leading-relaxed text-[var(--auralis-muted)]">
            All requested fixes were applied directly to the Android Kotlin source files under{' '}
            <code className="text-[var(--auralis-text)]">app/src/main/java/com/aeri/android/</code>.
            This web preview keeps the workspace server running on port 3000 while the Android project
            itself must be compiled and tested with Gradle in Android Studio or CI.
          </p>
        </section>

        <section className="mt-10">
          <h2 className="text-lg font-semibold text-white">Completed Android Changes</h2>
          <div className="mt-4 grid gap-4 sm:grid-cols-2">
            {updatedAreas.map(({ icon: Icon, title, summary }) => (
              <div
                key={title}
                className="rounded-2xl border border-[var(--auralis-border)] bg-[var(--auralis-surface)] p-5"
              >
                <div className="flex items-center gap-3">
                  <Icon className="h-5 w-5 shrink-0 text-[var(--auralis-accent)]" />
                  <h3 className="text-base font-semibold text-white">{title}</h3>
                </div>
                <p className="mt-2.5 text-sm leading-relaxed text-[var(--auralis-muted)]">
                  {summary}
                </p>
              </div>
            ))}
          </div>
        </section>

        <section className="mt-10 border-t border-[var(--auralis-border)] pt-8">
          <h2 className="text-lg font-semibold text-white">Added Unit Tests</h2>
          <div className="mt-4 divide-y divide-[var(--auralis-border)] rounded-2xl border border-[var(--auralis-border)] bg-[var(--auralis-surface)]">
            {unitTestSuites.map((suite) => (
              <div key={suite.name} className="flex items-start gap-3 px-5 py-4">
                <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-[var(--auralis-accent)]" />
                <div>
                  <div className="text-sm font-semibold text-white">{suite.name}</div>
                  <div className="text-sm text-[var(--auralis-muted)]">{suite.focus}</div>
                </div>
              </div>
            ))}
          </div>
        </section>

        <footer className="mt-10 border-t border-[var(--auralis-border)] pt-6 text-xs text-[var(--auralis-muted)]">
          Run <code className="text-[var(--auralis-text)]">./gradlew assembleDebug testDebugUnitTest</code>{' '}
          locally or in CI to compile the APK and execute the JUnit suites.
        </footer>
      </div>
    </div>
  );
}
