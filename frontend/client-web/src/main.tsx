import '@fontsource-variable/inter';
import '@fontsource-variable/jetbrains-mono';
import './index.css';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter, createHashRouter, RouterProvider } from 'react-router-dom';
import { setTransport } from './api/http';
import { routes, setTestPanel } from './App';
import { config } from './config';
import { storage } from './lib/util';
import { setRealtime } from './state/trip';

if (storage.get('tulpar.theme') === 'light') document.documentElement.classList.remove('dark');

async function start() {
  if (config.isMock) {
    const [{ mockFetch, mockRealtime }, server, { drawTrafficTile }, { TestPanel }] = await Promise.all([
      import('./mock/transport'), import('./mock/server'), import('./mock/tiles'), import('./mock/TestPanel'),
    ]);
    // В тестовом режиме ссылка ведёт на эту же копию сайта, чтобы её можно было открыть. Настоящий сервер отдаёт свой адрес.
    server.setShareUrlBuilder((token) => (config.hashRouter ? `${location.href.split('#')[0]}#/track/${token}` : `${location.origin}/track/${token}`));
    server.setTileRenderer(drawTrafficTile);
    setTransport(mockFetch); setRealtime(mockRealtime); setTestPanel(TestPanel);
  } else {
    setRealtime((await import('./realtime/stomp')).stompRealtime);
  }
  const router = (config.hashRouter ? createHashRouter : createBrowserRouter)(routes);
  createRoot(document.getElementById('root')!).render(<RouterProvider router={router} />);
}
void start();
