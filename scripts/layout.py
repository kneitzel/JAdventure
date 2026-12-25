"""JADV-44, JADV-133. Bound each JavaFX run and keep the profile until exit."""
from test_processes import bounded, disposable_profile


def main():
    with disposable_profile() as home:
        for mode in ('save', 'restore', 'reset', 'corrupt'):
            if mode == 'corrupt':
                (home / '.jadventure/layout-game.json').write_text('{broken')
            bounded(['java', f'-Duser.home={home}', '--module-path', 'client/target/fx-modules',
                     '--add-modules', 'javafx.controls,javafx.swing',
                     '--enable-native-access=javafx.graphics,ALL-UNNAMED',
                     '-cp', 'client/target/test-classes:client/target/classes:client/target/image-input/*',
                     'org.jadv.client.LayoutCheck', mode], timeout=60)


if __name__ == '__main__':
    main()
