"""Shared fixtures for the Quiz smoke tests."""

import os


def prepare_postgres(docker, container, admin, password, migration):
    env = dict(os.environ, PGPASSWORD=admin, QUIZ_APP_DB_PASSWORD=password,
               QUIZ_MIGRATION_DB_PASSWORD=migration)

    sql = r"""
        \getenv app_password QUIZ_APP_DB_PASSWORD
        \getenv migration_password QUIZ_MIGRATION_DB_PASSWORD

        CREATE ROLE quiz_migrator LOGIN PASSWORD :'migration_password';
        CREATE ROLE quiz_app LOGIN PASSWORD :'app_password';
        CREATE DATABASE plugin_quiz OWNER quiz_migrator;
        \connect plugin_quiz

        REVOKE ALL ON DATABASE plugin_quiz FROM PUBLIC;
        GRANT CONNECT ON DATABASE plugin_quiz TO quiz_app;

        REVOKE ALL ON SCHEMA public FROM PUBLIC;
        GRANT USAGE ON SCHEMA public TO quiz_app;
        ALTER DEFAULT PRIVILEGES FOR ROLE quiz_migrator IN SCHEMA public
            GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO quiz_app;
    """

    docker(
        'exec', '-i', '--env', 'PGPASSWORD', '--env', 'QUIZ_APP_DB_PASSWORD',
        '--env', 'QUIZ_MIGRATION_DB_PASSWORD', container,
        'psql', '-X', '-U', 'postgres', '-v', 'ON_ERROR_STOP=1',
        input=sql, env=env,
    )

def control_route(deployer):
    template = (deployer / 'apps/ingress/nginx/configs/nginx.conf.tmpl').read_text()
    route = template.split('{{ if get .Vars.app "quiz_control" }}', 1)[1].split('{{ end }}', 1)[0]
    return 'set $environment_backend env_prod; ' + route
