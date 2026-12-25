// Pieces both pages share: theme, page frame, and one call shown in full.
import '@mantine/core/styles.css';
import './ui.css';
import { useEffect, useRef } from 'react';
import { createRoot } from 'react-dom/client';
import {
  ActionIcon, Alert, Avatar, Badge, Box, Card, Container, createTheme, Group, MantineProvider, Paper, Progress, RingProgress,
  ScrollArea, SimpleGrid, Stack, Tabs, Text, ThemeIcon, Timeline, Title, Tooltip, useComputedColorScheme, useMantineColorScheme,
} from '@mantine/core';
import {
  IconAlertTriangle, IconBrandWhatsapp, IconClock, IconEar, IconFlag, IconHandStop, IconMessage2, IconMoon, IconPhone, IconPhoneOff,
  IconRobot, IconShieldCheck, IconShieldCheckFilled, IconSun, IconTimeline,
} from '@tabler/icons-react';

const theme = createTheme({
  primaryColor: 'teal',
  primaryShade: { light: 8, dark: 5 },
  colors: { teal: ['#e6f4f1', '#cdebe4', '#a3d9cd', '#75c6b5', '#4bb3a0', '#2a9d89', '#128575', '#00776a', '#00695c', '#00493f'] },
  fontFamily: '"Segoe UI Variable Text", "Segoe UI", Roboto, system-ui, "Noto Sans Devanagari", "Nirmala UI", sans-serif',
  defaultRadius: 'md',
  headings: { fontWeight: '650' },
});

export function mount(page) {
  createRoot(document.getElementById('root')).render(
    <MantineProvider theme={theme} defaultColorScheme="auto">{page}</MantineProvider>,
  );
}

export const LEVELS = {
  safe: { color: 'teal', label: 'Safe', title: 'No signs of a scam', Icon: IconShieldCheck },
  caution: { color: 'yellow', label: 'Be careful', title: 'Some warning signs', Icon: IconAlertTriangle },
  scam: { color: 'red', label: 'Scam', title: 'This is likely a scam', Icon: IconHandStop },
};

export const clock = (ms) => `${Math.floor(ms / 60000)}:${String(Math.floor((ms % 60000) / 1000)).padStart(2, '0')}`;
export const when = (t) => new Date(t).toLocaleString([], { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
export const callerOf = (c) => c.otherNumber || c.label.replace(/^Demo: /, '');

export function Frame({ title, subtitle, right, children }) {
  const { setColorScheme } = useMantineColorScheme();
  const dark = useComputedColorScheme('light') === 'dark';
  return (
    <>
      <Box component="header" className="top">
        <Container size="xl" py="sm">
          <Group justify="space-between" wrap="nowrap">
            <Group wrap="nowrap" gap="sm" miw={0}>
              <ThemeIcon size={44} radius="md"><IconShieldCheckFilled size={26} /></ThemeIcon>
              <Box miw={0}>
                <Title order={1} size="h3" lh={1.2}>{title}</Title>
                {subtitle && <Text size="sm" c="dimmed" truncate>{subtitle}</Text>}
              </Box>
            </Group>
            <Group wrap="nowrap" gap="xs">
              <Group gap="xs" visibleFrom="sm">{right}</Group>
              <Tooltip label={dark ? 'Light mode' : 'Dark mode'}>
                <ActionIcon variant="default" size="lg" aria-label={dark ? 'Light mode' : 'Dark mode'} onClick={() => setColorScheme(dark ? 'light' : 'dark')}>
                  {dark ? <IconSun size={18} /> : <IconMoon size={18} />}
                </ActionIcon>
              </Tooltip>
            </Group>
          </Group>
        </Container>
      </Box>
      <Container size="xl" py="lg">{children}</Container>
    </>
  );
}

export function LiveDot({ label = 'Live' }) {
  return <Badge color="red" variant="light" leftSection={<span className="dot" />}>{label}</Badge>;
}

export function LevelBadge({ call }) {
  const l = LEVELS[call.level];
  if (call.cut) return <Badge color="red" variant="filled" leftSection={<IconPhoneOff size={12} />}>Stopped</Badge>;
  return <Badge color={l.color} variant="light" leftSection={<l.Icon size={12} />}>{l.label}</Badge>;
}

export function CallList({ calls, selected, onSelect, empty }) {
  if (!calls.length) return <Text c="dimmed" size="sm" py="md">{empty}</Text>;
  return (
    <Stack gap={6}>
      {calls.map((c) => (
        <Paper key={c.id} component="button" type="button" p="sm" className="call" data-on={c.id === selected || undefined} aria-pressed={c.id === selected} onClick={() => onSelect(c.id)}>
          <Group wrap="nowrap" gap="sm">
            <Avatar color={LEVELS[c.level].color} radius="xl" visibleFrom="lg"><IconPhone size={19} /></Avatar>
            <Box flex={1} miw={0} ta="left">
              <Text fw={600} size="sm" truncate>{callerOf(c)}</Text>
              <Text size="xs" c="dimmed" truncate>{c.scamType || (c.endedAt ? `${when(c.startedAt)} · ${clock(c.endedAt - c.startedAt)}` : 'Call in progress')}</Text>
            </Box>
            {c.endedAt ? <LevelBadge call={c} /> : <LiveDot />}
          </Group>
        </Paper>
      ))}
    </Stack>
  );
}

/** Mark the exact words that triggered a rule. */
function Marked({ text, hits }) {
  const words = [...new Set(hits.flatMap((h) => h.matches || [h.match]).filter(Boolean))].sort((a, b) => b.length - a.length);
  if (!words.length) return text;
  const re = new RegExp(`(${words.map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'gi');
  return text.split(re).map((part, i) => (i % 2 ? <mark key={i}>{part}</mark> : part));
}

function Transcript({ call, interim }) {
  const box = useRef(null);
  useEffect(() => { box.current?.scrollTo({ top: box.current.scrollHeight, behavior: 'smooth' }); }, [call.id, call.lines.length, interim]);
  if (!call.lines.length && !interim) return <Text c="dimmed" size="sm">{call.endedAt ? 'Nothing was heard on this call.' : 'Waiting for someone to speak…'}</Text>;
  return (
    <ScrollArea.Autosize mah={420} viewportRef={box} offsetScrollbars>
      <Stack gap="xs">
        {call.lines.map((l, i) => (
          <Box key={i} className="line" data-side={l.speaker === 'Parent' ? 'right' : 'left'}>
            <Text size="xs" c="dimmed">{l.speaker ? `${l.speaker} · ` : ''}{clock(l.t)}</Text>
            <Paper className="said" px="sm" py={7}><Text size="sm"><Marked text={l.text} hits={call.ruleHits} /></Text></Paper>
          </Box>
        ))}
        {interim && !call.endedAt && <Text size="sm" c="dimmed" fs="italic">{interim}…</Text>}
      </Stack>
    </ScrollArea.Autosize>
  );
}

const EVENT_ICON = { cut: IconPhoneOff, level: IconFlag, app: IconPhone, twilio: IconEar, stt: IconAlertTriangle, signal: IconAlertTriangle };

function Events({ call }) {
  const events = call.events || [];
  if (!events.length) return <Text c="dimmed" size="sm">Nothing recorded for this call.</Text>;
  return (
    <Timeline bulletSize={26} lineWidth={2} active={events.length}>
      {events.map((e, i) => {
        const Icon = EVENT_ICON[e.kind] || IconClock;
        const bad = e.kind === 'cut' || e.kind === 'stt' || (e.kind === 'level' && /scam/.test(e.text));
        return <Timeline.Item key={i} color={bad ? 'red' : 'teal'} bullet={<Icon size={14} />} title={<Text size="sm" className="wrap">{e.text}</Text>}><Text size="xs" c="dimmed">{clock(e.t)}</Text></Timeline.Item>;
      })}
    </Timeline>
  );
}

function Alerts({ call }) {
  if (!call.alerts.length) return <Text c="dimmed" size="sm">No messages were needed.</Text>;
  return (
    <Stack className="chat" gap="sm" p="md">
      {call.alerts.map((a, i) => (
        <Paper key={i} className="bubble" px="sm" py="xs">
          <Text size="xs" fw={600} c="teal">To {a.to}</Text>
          <Text size="sm" className="wrap">{a.body}</Text>
          <Text size="xs" c={a.ok || a.dryRun ? 'dimmed' : 'red'} ta="right">{a.dryRun ? 'Preview, not sent' : a.ok ? `Sent ${clock(a.at)} into the call` : `Failed: ${a.error}`}</Text>
        </Paper>
      ))}
    </Stack>
  );
}

const Panel = ({ title, Icon, children }) => (
  <Card withBorder padding="lg">
    <Group gap="xs" mb="md"><Icon size={18} className="dim" /><Title order={3} size="h5">{title}</Title></Group>
    {children}
  </Card>
);

/** One call in full: the verdict, what was said, why, and what Kavach did. */
export function CallDetail({ call, interim }) {
  const l = LEVELS[call.level];
  const summary = call.cut ? call.cut.reason : call.familySummary || (call.level !== 'safe' ? 'Do not share any OTP, PIN or money.' : call.lines.length || !call.endedAt ? 'Nothing so far matches a known scam.' : 'Kavach did not hear any speech on this call.');
  return (
    <Stack>
      <Card withBorder padding="lg" className="verdict" data-level={call.level} aria-live="polite">
        <Group wrap="nowrap" align="center" gap="lg">
          <RingProgress
            size={118} thickness={11} roundCaps sections={[{ value: call.risk, color: l.color }]} aria-label={`Risk ${call.risk} out of 100`}
            label={<Box ta="center"><Text fw={700} fz={27} lh={1}>{call.risk}</Text><Text size="xs" c="dimmed">risk</Text></Box>}
          />
          <Box flex={1} miw={0}>
            <Group gap="xs" mb={4}>{call.endedAt ? <LevelBadge call={call} /> : <LiveDot label="Call in progress" />}{call.test && <Badge variant="default">Test</Badge>}</Group>
            <Title order={2} size="h3">{call.cut ? 'Kavach stopped this call' : l.title}</Title>
            <Text className="wrap" mt={4}>{summary}</Text>
            <Text size="sm" c="dimmed" mt={6}>
              {callerOf(call)} · {when(call.startedAt)}{call.endedAt ? ` · ${clock(call.endedAt - call.startedAt)}` : ''}{call.cut ? ` · stopped at ${clock(call.cut.at)}` : ''}
            </Text>
          </Box>
        </Group>
      </Card>

      <SimpleGrid cols={{ base: 1, md: 2 }}>
        <Panel title="What was said" Icon={IconMessage2}><Transcript call={call} interim={interim} /></Panel>
        <Panel title="Why" Icon={IconFlag}>
          <Stack gap="sm">
            {call.scamType && <Group gap="xs"><Text size="sm" c="dimmed">Looks like</Text><Badge color="red" variant="light" tt="none">{call.scamType}</Badge></Group>}
            {call.redFlags.length === 0 && <Text c="dimmed" size="sm">No warning signs{call.endedAt ? '.' : ' so far.'}</Text>}
            {call.redFlags.map((f, i) => (
              <Paper key={i} className="flag" p="sm"><Text size="sm" className="wrap">“{f.quote}”</Text><Text size="xs" c="dimmed" mt={2}>{f.why}</Text></Paper>
            ))}
            <Score label="Scam phrases" Icon={IconFlag} value={call.ruleScore} />
            <Score label="AI judge" Icon={IconRobot} value={call.aiRisk} off={call.aiError ? 'Not available on this call' : call.source === 'demo' ? 'Off in public demos' : 'Not used on this call'} />
          </Stack>
        </Panel>
      </SimpleGrid>

      <Card withBorder padding="lg">
        <Tabs defaultValue="alerts" key={call.id}>
          <Tabs.List mb="md">
            <Tabs.Tab value="alerts" leftSection={<IconBrandWhatsapp size={16} />}>WhatsApp alerts ({call.alerts.length})</Tabs.Tab>
            <Tabs.Tab value="events" leftSection={<IconTimeline size={16} />}>What Kavach did</Tabs.Tab>
          </Tabs.List>
          <Tabs.Panel value="alerts"><Alerts call={call} /></Tabs.Panel>
          <Tabs.Panel value="events"><Events call={call} /></Tabs.Panel>
        </Tabs>
      </Card>
    </Stack>
  );
}

function Score({ label, Icon, value, off }) {
  const color = value >= 70 ? 'red' : value >= 40 ? 'yellow' : 'teal';
  return (
    <Box>
      <Group justify="space-between" mb={4}><Group gap={6}><Icon size={15} className="dim" /><Text size="sm">{label}</Text></Group><Text size="sm" fw={600} c={value == null ? 'dimmed' : undefined}>{value == null ? off : `${value}/100`}</Text></Group>
      {value != null && <Progress value={value} color={color} aria-label={label} />}
    </Box>
  );
}

export const Problem = ({ title, children }) => <Alert color="red" title={title} icon={<IconAlertTriangle />}>{children}</Alert>;
