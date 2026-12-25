import {defineConfig} from 'vite';
import react from '@vitejs/plugin-react';
import {gscCallbackProxy} from './gscCallbackProxy.mjs';
export default defineConfig({plugins:[gscCallbackProxy(),react()],server:{proxy:{'/api':'http://127.0.0.1:8080','/login':'http://127.0.0.1:8080','/logout':'http://127.0.0.1:8080'}}});
