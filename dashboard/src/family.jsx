// Family dashboard: one family's protected calls, why they were flagged, and the phone's log.
import { useCallback, useEffect, useRef, useState } from 'react';
import { Badge, Card, Center, Code, CopyButton, Button, Grid, Group, Loader, ScrollArea, SimpleGrid, Stack, Tabs, Text, ThemeIcon, Title } from '@mantine/core';
import { IconBrandWhatsapp, IconDeviceMobile, IconPhoneCheck, IconPhoneOff, IconShieldCheck } from '@tabler/icons-react';
import { CallDetail, CallList, Frame, LiveDot, mount, Problem, when } from './ui.jsx';

const familyId = location.pathname.split('/').pop();
const key = new URLSearchParams(location.search).get('k') || '';

const Stat = ({ label, value, Icon, color = 'teal' }) => (
  <Card withBorder padding="md">
    <Group wrap="nowrap"><ThemeIcon visibleFrom="sm" variant="light" color={color} size={42}><Icon size={22} /></ThemeIcon><div><Text fz={25} fw={700} lh={1.1}>{value}</Text><Text size="sm" c="dimmed">{label}</Text></div></Group>
  </Card>
);

function Family() {
  const [data, setData] = useState(null);
  const [problem, setProblem] = useState('');
  const [picked, setPicked] = useState(null);
  const newest = useRef(null);

  const refresh = useCallback(async () => {
    try {
      const res = await fetch(`/api/f/${encodeURIComponent(familyId)}?k=${encodeURIComponent(key)}`);
      if (!res.ok) { setProblem('link'); return false; }
      const d = await res.json();
      setProblem('');
      setData(d);
      if (d.calls[0]?.id !== newest.current) { newest.current = d.calls[0]?.id; setPicked(d.calls[0]?.id); } // follow a new call
      return d.appConnected || d.calls.some((c) => !c.endedAt);
    } catch {
      setProblem('offline');
      return false;
    }
  }, []);

  // Every 2 s during a call, every 10 s otherwise, and not at all in a hidden tab: a page left open
  // all day would otherwise use up much of the free hosting plan's daily requests.
  useEffect(() => {
    let timer;
    let stopped = false;
    const loop = async () => {
      const live = document.hidden ? false : await refresh();
      if (!stopped) timer = setTimeout(loop, live ? 2000 : 10000);
    };
    const shown = () => { if (!document.hidden) refresh(); };
    loop();
    document.addEventListener('visibilitychange', shown);
    return () => { stopped = true; clearTimeout(timer); document.removeEventListener('visibilitychange', shown); };
  }, [refresh]);

  if (problem === 'link') return <Frame title="Kavach"><Problem title="This link does not work">Open the dashboard link from your newest Kavach welcome message on WhatsApp.</Problem></Frame>;
  if (!data) return <Frame title="Kavach">{problem ? <Problem title="Cannot reach Kavach">Trying again…</Problem> : <Center py={120}><Loader /></Center>}</Frame>;

  const { family, calls, debug, appConnected } = data;
  const call = calls.find((c) => c.id === picked) || calls[0];
  const log = debug.map((e) => `${new Date(e.at).toLocaleTimeString()}  ${e.msg}`).join('\n');
  const onCall = calls.some((c) => !c.endedAt);
  const name = family.parentName && family.parentName !== 'your parent' ? family.parentName : 'Your parent';

  return (
    <Frame
      title={`${name}’s phone`} subtitle={family.parentPhone}
      right={onCall ? <LiveDot label="On a protected call" /> : <Badge color="teal" variant="light" size="lg" leftSection={<IconShieldCheck size={14} />}>Protection set up</Badge>}
    >
      {problem && <Problem title="Connection lost">Showing the last known calls. Trying again…</Problem>}
      <SimpleGrid cols={3} spacing={{ base: 'xs', sm: 'lg' }} mb="lg">
        <Stat label="Calls checked" value={calls.length} Icon={IconPhoneCheck} />
        <Stat label="Scam calls stopped" value={calls.filter((c) => c.cut).length} Icon={IconPhoneOff} color="red" />
        <Stat label="Alerts sent" value={calls.reduce((n, c) => n + c.alerts.filter((a) => a.ok && !a.dryRun).length, 0)} Icon={IconBrandWhatsapp} />
      </SimpleGrid>
      <Tabs defaultValue="calls">
        <Tabs.List mb="lg">
          <Tabs.Tab value="calls" leftSection={<IconPhoneCheck size={16} />}>Calls</Tabs.Tab>
          <Tabs.Tab value="phone" leftSection={<IconDeviceMobile size={16} />}>Phone and setup</Tabs.Tab>
        </Tabs.List>
        <Tabs.Panel value="calls">
          {calls.length === 0 ? (
            <Card withBorder py={70}>
              <Stack align="center" gap="xs"><ThemeIcon size={64} radius="xl" variant="light"><IconShieldCheck size={36} /></ThemeIcon><Title order={2} size="h4">No calls checked yet</Title><Text c="dimmed" ta="center" maw={420}>When an unknown number calls, the call appears here while it is happening.</Text></Stack>
            </Card>
          ) : (
            <Grid gap="lg">
              <Grid.Col span={{ base: 12, md: 4, lg: 3.5 }}><Card withBorder padding="sm"><CallList calls={calls} selected={call?.id} onSelect={setPicked} /></Card></Grid.Col>
              <Grid.Col span={{ base: 12, md: 8, lg: 8.5 }}>{call && <CallDetail call={call} />}</Grid.Col>
            </Grid>
          )}
        </Tabs.Panel>
        <Tabs.Panel value="phone">
          <Stack>
            <Card withBorder padding="lg">
              <SimpleGrid cols={{ base: 1, sm: 3 }}>
                <div><Text size="sm" c="dimmed">Parent’s number</Text><Text fw={600}>{family.parentPhone}</Text></div>
                <div><Text size="sm" c="dimmed">Parent agreed on</Text><Text fw={600}>{family.consentAt ? when(family.consentAt) : 'Not recorded'}</Text></div>
                <div><Text size="sm" c="dimmed">App</Text><Text fw={600}>{appConnected ? 'Connected (on a call)' : 'Waiting for a call'}</Text></div>
              </SimpleGrid>
            </Card>
            <Card withBorder padding="lg">
              <Group justify="space-between" mb="sm">
                <div><Title order={3} size="h5">Phone log</Title><Text size="sm" c="dimmed">Technical details from the Kavach app, for finding problems.</Text></div>
                <CopyButton value={log}>{({ copied, copy }) => <Button variant="default" size="xs" onClick={copy} disabled={!log}>{copied ? 'Copied' : 'Copy log'}</Button>}</CopyButton>
              </Group>
              <ScrollArea.Autosize mah={460}><Code block className="log">{log || 'Nothing yet.'}</Code></ScrollArea.Autosize>
            </Card>
          </Stack>
        </Tabs.Panel>
      </Tabs>
    </Frame>
  );
}

mount(<Family />);
