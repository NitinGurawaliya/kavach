// Main page: plays demo calls for anyone, and shows every real call to the owner.
import { useEffect, useMemo, useState } from 'react';
import { Badge, Button, Card, Checkbox, Grid, Stack, Text, ThemeIcon, Title } from '@mantine/core';
import { IconPlayerPlayFilled, IconShieldCheck } from '@tabler/icons-react';
import { CallDetail, CallList, Frame, mount, Problem } from './ui.jsx';

// Open the dashboard as /#key=ADMIN_KEY to see real calls. The part after # never reaches the server logs.
const adminKey = new URLSearchParams(location.hash.slice(1)).get('key') || '';

function useLiveCalls() {
  const [calls, setCalls] = useState({});
  const [interim, setInterim] = useState({});
  const [picked, setPicked] = useState(null);
  const [warning, setWarning] = useState('');
  const [badKey, setBadKey] = useState(false);

  useEffect(() => {
    let ws;
    let timer;
    let stopped = false;
    let useKey = Boolean(adminKey);
    const known = new Set();
    const connect = () => {
      ws = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/live`);
      ws.onopen = () => { if (useKey) ws.send(JSON.stringify({ type: 'auth', key: adminKey })); };
      ws.onmessage = (e) => {
        const msg = JSON.parse(e.data);
        if (msg.type === 'snapshot') {
          msg.sessions.forEach((s) => known.add(s.id));
          setCalls((old) => ({ ...old, ...Object.fromEntries(msg.sessions.map((s) => [s.id, s])) }));
        } else if (msg.session) {
          if (!known.has(msg.session.id)) { known.add(msg.session.id); setPicked(msg.session.id); } // follow a new call
          setCalls((old) => ({ ...old, [msg.session.id]: msg.session }));
          setInterim((old) => ({ ...old, [msg.session.id]: '' }));
        } else if (msg.type === 'interim') {
          setInterim((old) => ({ ...old, [msg.id]: msg.text }));
        } else if (msg.type === 'warning') {
          setWarning(msg.message);
        }
      };
      ws.onclose = (e) => {
        if (e.code === 1008) { useKey = false; setBadKey(true); }
        if (!stopped) timer = setTimeout(connect, 1500);
      };
    };
    connect();
    return () => { stopped = true; clearTimeout(timer); ws.close(); };
  }, []);

  const list = useMemo(() => Object.values(calls).sort((a, b) => b.startedAt - a.startedAt), [calls]);
  return { list, interim, picked, setPicked, warning, badKey };
}

function Home() {
  const { list, interim, picked, setPicked, warning, badKey } = useLiveCalls();
  const [status, setStatus] = useState(null);
  const [samples, setSamples] = useState([]);
  const [realAlerts, setRealAlerts] = useState(false);
  const [busy, setBusy] = useState('');
  const [error, setError] = useState('');
  const call = list.find((c) => c.id === picked) || list[0];

  useEffect(() => {
    fetch('/api/status').then((r) => r.json()).then(setStatus).catch(() => setError('Cannot reach the server.'));
    fetch('/api/samples').then((r) => r.json()).then(setSamples).catch(() => {});
  }, []);

  const play = async (id) => {
    setBusy(id);
    setError('');
    try {
      const res = await fetch(`/api/demo/${id}${realAlerts ? '?alerts=1' : ''}`, { method: 'POST', headers: adminKey ? { authorization: `Bearer ${adminKey}` } : {} });
      if (!res.ok) setError((await res.json()).error);
    } catch {
      setError('Cannot reach the server.');
    }
    setBusy('');
  };

  const part = (on, name) => <Badge key={name} variant="light" color={on ? 'teal' : 'gray'}>{name}{on ? '' : ' off'}</Badge>;
  return (
    <Frame
      title="Kavach" subtitle="Listens to calls from unknown numbers and stops scams"
      right={status && [part(status.speechToText, 'Speech to text'), part(status.aiJudge, 'AI judge'), part(status.alerts !== 'dry-run', 'WhatsApp alerts')]}
    >
      <Stack>
        {badKey && <Problem title="That admin key is wrong">Showing demo calls only.</Problem>}
        {warning && <Problem title="Something needs attention">{warning}</Problem>}
        <Grid gap="lg">
          <Grid.Col span={{ base: 12, md: 4, lg: 3.5 }}>
            <Stack>
              <Card withBorder padding="lg">
                <Title order={2} size="h5">Play a demo call</Title>
                <Text size="sm" c="dimmed" mb="md">Watch Kavach judge a call as it happens.</Text>
                <Stack gap="xs">
                  {samples.map((s) => (
                    <Button key={s.id} variant="light" justify="flex-start" h="auto" py={9} loading={busy === s.id} leftSection={<IconPlayerPlayFilled size={14} />} onClick={() => play(s.id)} styles={{ label: { whiteSpace: 'normal', textAlign: 'left', lineHeight: 1.4, overflow: 'visible' } }}>{s.title}</Button>
                  ))}
                </Stack>
                {adminKey && !badKey && <Checkbox mt="md" label="Really send the WhatsApp alerts" checked={realAlerts} onChange={(e) => setRealAlerts(e.currentTarget.checked)} />}
                {error && <Text c="red" size="sm" mt="sm" role="status">{error}</Text>}
              </Card>
              <Card withBorder padding="sm">
                <Title order={2} size="h5" p="xs">Calls</Title>
                <Stack px="xs" gap={0}><CallList calls={list} selected={call?.id} onSelect={setPicked} empty="No calls yet." /></Stack>
                {(!adminKey || badKey) && <Text size="xs" c="dimmed" p="xs">Demo calls only. Families see their real calls on their own private page.</Text>}
              </Card>
            </Stack>
          </Grid.Col>
          <Grid.Col span={{ base: 12, md: 8, lg: 8.5 }}>
            {call ? <CallDetail call={call} interim={interim[call.id]} /> : (
              <Card withBorder py={90}><Stack align="center" gap="xs"><ThemeIcon size={64} radius="xl" variant="light"><IconShieldCheck size={36} /></ThemeIcon><Title order={2} size="h4">Ready to listen</Title><Text c="dimmed">Pick a demo call to see how Kavach reacts.</Text></Stack></Card>
            )}
          </Grid.Col>
        </Grid>
      </Stack>
    </Frame>
  );
}

mount(<Home />);
