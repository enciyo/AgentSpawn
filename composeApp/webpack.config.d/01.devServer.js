;(function (config) {
    config.devServer = config.devServer || {};
    config.devServer.port = Number(process.env.WEB_PORT) || 3000;
    config.devServer.open = false;
    config.devServer.hot = true;
})(config);
