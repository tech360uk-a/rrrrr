# Ubuntu Reverse-Proxy & HTTPS Portal Deployment Guide

Files under `deploy/ubuntu/` provide automated TLS termination (via `steveltn/https-portal`) and Nginx forwarding to an internal Android `ALO Gateway` node (`LocalHttpGatewayServer`) running on your private LAN or VPN:

1. Copy `.env.production.example` to `.env.production` and fill in your domain (`ALO_PRIMARY_DOMAIN`), LAN gateway IP (`ALO_GATEWAY_UPSTREAM_IP`), and port (`8080`).
2. Review `deploy/ubuntu/nginx.conf` and `deploy/ubuntu/docker-compose.yml`.
3. Deploy:
   ```bash
   cd deploy/ubuntu
   chmod +x *.sh
   ./deploy.sh
   ```
4. Ongoing lifecycle:
   - `./health-check.sh` verifies container and LAN gateway node reachability.
   - `./update.sh` takes a tar archive backup in `backups/`, pulls updated proxy images, recreates containers cleanly, and re-runs health verification.
   - `./rollback.sh` restores the latest backup archive from `backups/`.

> Note: The standalone CRM web application, PostgreSQL/Redis cluster, and Coturn server are NOT part of this Android Gradle repository and must be provisioned separately on your target host if not already deployed.
