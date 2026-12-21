import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// The suite registers http://localhost:5177/ as the application's redirect URI and CORS origin.
export default defineConfig({ plugins: [react()], server: { host: 'localhost', port: 5177, strictPort: true } });
