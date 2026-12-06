<?php

declare(strict_types=1);

namespace RageKit\Cli\Slint\Elements;

final class StackCompiler implements ElementCompiler
{
    public function tags(): array
    {
        return array_keys(self::LAYOUTS);
    }

    private const LAYOUTS = ['VStack' => 'VerticalLayout', 'HStack' => 'HorizontalLayout'];
}
