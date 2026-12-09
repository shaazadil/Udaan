import React, { useState } from 'react';
import { Card, CardHeader } from '../../components/ui/Card';
import { Button } from '../../components/ui/Button';
import { Input } from '../../components/ui/Input';
import { useTheme, type ThemePreference } from '../../context/ThemeContext';
import { IconSun, IconMoon } from '../../components/brand/Icons';

export const SettingsPage: React.FC = () => {
  const { theme, setTheme } = useTheme();
  const [userName, setUserName] = useState(
    localStorage.getItem('udaan_user_name') || ''
  );
  const [targetRole, setTargetRole] = useState(
    localStorage.getItem('udaan_target_role') || ''
  );
  const [savedSuccess, setSavedSuccess] = useState(false);

  const handleSave = (e: React.FormEvent) => {
    e.preventDefault();
    localStorage.setItem('udaan_user_name', userName);
    localStorage.setItem('udaan_target_role', targetRole);
    setSavedSuccess(true);
    setTimeout(() => setSavedSuccess(false), 2500);
  };

  return (
    <div className="space-y-6 font-sans max-w-4xl">
      <div className="pb-4 border-b border-neutral-border">
        <span className="text-xs uppercase font-semibold tracking-wider text-forest">
          System Preferences
        </span>
        <h1 className="text-2xl md:text-3xl font-serif font-bold text-charcoal mt-0.5">
          Console Settings
        </h1>
        <p className="text-sm text-neutral-muted mt-1">
          Manage your workspace display preferences and career goals.
        </p>
      </div>

      {savedSuccess && (
        <div className="p-3.5 rounded-lg bg-status-success-bg text-status-success border border-status-success/20 text-xs">
          Preferences saved successfully to local session.
        </div>
      )}

      {/* Profile Preferences */}
      <Card>
        <CardHeader
          title="Candidate Identity"
          subtitle="Displayed across dashboard evaluations and report exports"
        />
        <form onSubmit={handleSave} className="space-y-4 max-w-lg">
          <Input
            label="Display Name"
            value={userName}
            onChange={(e) => setUserName(e.target.value)}
            required
          />
          <Input
            label="Target Career Goal"
            value={targetRole}
            onChange={(e) => setTargetRole(e.target.value)}
            required
          />
          <Button type="submit" size="sm" variant="primary">
            Save Preferences
          </Button>
        </form>
      </Card>

      {/* Appearance & Theme */}
      <Card>
        <CardHeader
          title="Workspace Appearance"
          subtitle="Choose your preferred workspace theme across all modules"
        />
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 max-w-lg">
          {(
            [
              {
                id: 'light' as ThemePreference,
                title: 'Light Mode',
                desc: 'Warm ivory paper and forest ink',
                icon: <IconSun size={16} />,
              },
              {
                id: 'dark' as ThemePreference,
                title: 'Dark Mode',
                desc: 'Deep obsidian surfaces with warm gold',
                icon: <IconMoon size={16} />,
              },
            ]
          ).map((opt) => {
            const active = theme === opt.id;
            return (
              <button
                key={opt.id}
                type="button"
                onClick={() => setTheme(opt.id)}
                className={`p-3.5 rounded-xl border text-left transition-colors ${
                  active
                    ? 'bg-forest-surface border-forest text-charcoal'
                    : 'bg-ivory/60 border-neutral-border hover:bg-ivory-warm text-charcoal'
                }`}
              >
                <div className="flex items-center justify-between mb-1.5">
                  <span className={active ? 'text-forest' : 'text-neutral-muted'}>
                    {opt.icon}
                  </span>
                  {active && (
                    <span className="text-[10px] font-bold uppercase tracking-wider text-forest">
                      Active
                    </span>
                  )}
                </div>
                <div className="text-xs font-semibold text-charcoal">{opt.title}</div>
                <div className="text-[11px] text-neutral-muted mt-0.5 leading-snug">
                  {opt.desc}
                </div>
              </button>
            );
          })}
        </div>
      </Card>
    </div>
  );
};
