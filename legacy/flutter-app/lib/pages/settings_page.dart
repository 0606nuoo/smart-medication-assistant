import 'package:flutter/material.dart';

import 'plan_form_page.dart';

class SettingsPage extends StatelessWidget {
  const SettingsPage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('设置')),
      body: ListView(
        children: [
          ListTile(
            leading: const Icon(Icons.edit_calendar),
            title: const Text('服药计划'),
            subtitle: const Text('查看与编辑服药计划'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () {
              Navigator.of(context).push(
                MaterialPageRoute(
                  builder: (_) => const PlanFormPage(planId: null),
                ),
              );
            },
          ),
          const ListTile(
            leading: Icon(Icons.color_lens_outlined),
            title: Text('主题'),
            subtitle: Text('跟随系统'),
            enabled: false,
          ),
          const ListTile(
            leading: Icon(Icons.info_outline),
            title: Text('关于'),
            subtitle: Text('智能服药助手 v0.1.0'),
          ),
        ],
      ),
    );
  }
}
