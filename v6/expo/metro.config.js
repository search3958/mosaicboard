// Metro config for the mosaicboard v6 Expo demo.
// The engine lives one directory up (v6/core, v6/renderer/rn, v6/wren), so the
// project watches the whole v6 folder while node_modules stays inside expo/.

const path = require('path');
const { getDefaultConfig } = require('expo/metro-config');

const projectRoot = __dirname;
const v6Root = path.resolve(projectRoot, '..');

const config = getDefaultConfig(projectRoot);
config.projectRoot = projectRoot;
config.watchFolders = [v6Root];
config.resolver.nodeModulesPaths = [path.resolve(projectRoot, 'node_modules')];

module.exports = config;
