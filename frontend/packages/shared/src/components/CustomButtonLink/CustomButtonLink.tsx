import { Button, ButtonProps } from '@mui/material';
import { DOMAttributes, FC } from 'react';
import { Link, LinkProps } from 'react-router';

// Event handlers must support both the link and the disabled button root.
type CustomButtonLinkProps = Omit<
  ButtonProps,
  keyof DOMAttributes<HTMLElement> | 'ref' | 'href' | 'component'
> &
  DOMAttributes<HTMLElement> &
  Pick<LinkProps, 'target' | 'rel' | 'to'>;

export const CustomButtonLink: FC<CustomButtonLinkProps> = ({
  to,
  target,
  rel,
  disabled,
  onClick,
  fullWidth,
  sx = [],
  ...btnProps
}) => {
  // Without a wrapper, flex-column parents would stretch a default-width link.
  const buttonSx = [
    { width: fullWidth ? '100%' : 'fit-content' },
    ...(Array.isArray(sx) ? sx : [sx]),
  ];

  if (disabled) {
    return (
      <Button
        {...btnProps}
        component="button"
        disabled
        fullWidth={fullWidth}
        sx={buttonSx}
      />
    );
  }

  return (
    <Button
      {...btnProps}
      component={Link}
      to={to}
      target={target}
      rel={rel}
      onClick={onClick}
      fullWidth={fullWidth}
      sx={buttonSx}
    />
  );
};
