import '@fontsource-variable/inter';
import '@fontsource-variable/jetbrains-mono';
import './index.css';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter, createHashRouter, RouterProvider } from 'react-router-dom';
import { setTransport } from './api/http';
import { routes, setTestPanel } from './App';
import { config, testLogin } from './config';
import { storage } from './lib/util';

if (storage.get('tulpar.crm.theme') === 'dark') document.documentElement.classList.add('dark');

async function start() {
  // Условие записано так, чтобы при сборке для настоящего сервера тестовый код не попал в файлы совсем.
  if (import.meta.env.VITE_API_MODE === 'mock') {
    const [{ mockFetch }, { TestPanel }, { TEST_LOGIN }] = await Promise.all([import('./mock/transport'), import('./mock/TestPanel'), import('./mock/server')]);
    testLogin.value = TEST_LOGIN; setTransport(mockFetch); setTestPanel(TestPanel);
  }
  const router = (config.hashRouter ? createHashRouter : createBrowserRouter)(routes);
  createRoot(document.getElementById('root')!).render(<RouterProvider router={router} />);
}
void start();
